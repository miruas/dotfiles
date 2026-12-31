package dev.miruas.code;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import org.json.JSONObject;

/** Only the matching Infra Control package can carry the encrypted envelopes.
 * The launcher has no network permission. The desktop keys are wrapped to this installation. */
final class Channel {
    private static final Object TRANSPORT = new Object();
    private static final String INFRA = "dev.miruas.infra";
    private static final String ALIAS = "opencode-wrap-v1";
    private static final Uri URI = Uri.parse("content://dev.miruas.infra.code");
    private final Context context;
    private SealedBox cipher;
    private String fingerprint = "";

    static final class Failure extends IOException {
        final String code;
        Failure(String code) { super(code); this.code = code; }
    }

    Channel(Context app) { context = app.getApplicationContext(); }

    boolean unlocked() { return !context.getSystemService(KeyguardManager.class).isDeviceLocked(); }
    String fingerprint() { return fingerprint; }

    private static void save(File file, byte[] bytes) throws IOException {
        var writer = new AtomicFile(file);
        var out = writer.startWrite();
        try { out.write(bytes); writer.finishWrite(out); }
        catch (IOException ex) { writer.failWrite(out); throw ex; }
    }

    synchronized void prepare() throws Exception {
        if (!unlocked()) throw new Failure("locked");
        if (cipher != null) return;
        var store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            var generator = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
            var spec = new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(2048).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                .setUnlockedDeviceRequired(true);
            if (Build.VERSION.SDK_INT >= 35) spec.setMgf1Digests(KeyProperties.DIGEST_SHA256);
            generator.initialize(spec.build());
            generator.generateKeyPair();
        }
        byte[] der = store.getCertificate(ALIAS).getPublicKey().getEncoded();
        var hash = MessageDigest.getInstance("SHA-256").digest(der);
        var label = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            if (i > 0 && i % 2 == 0) label.append(' ');
            label.append(String.format(Locale.ROOT, "%02X", hash[i]));
        }
        fingerprint = label.toString();
        File directory = context.getExternalFilesDir(null);
        File local = new File(context.getNoBackupFilesDir(), "desktop.bin");
        if (!local.isFile() && directory != null) save(new File(directory, "public.der"), der);
        File incoming = directory == null ? null : new File(directory, "desktop.bin");
        boolean importing = !local.isFile() && incoming != null && incoming.isFile();
        File source = importing ? incoming : local;
        if (!source.isFile() || source.length() != 256) throw new Failure("pair");
        byte[] wrapped = Files.readAllBytes(source.toPath());
        var oaep = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        oaep.init(Cipher.DECRYPT_MODE, (PrivateKey)store.getKey(ALIAS, null),
            new OAEPParameterSpec("SHA-256", "MGF1",
                Build.VERSION.SDK_INT >= 35 ? MGF1ParameterSpec.SHA256 : MGF1ParameterSpec.SHA1,
                PSource.PSpecified.DEFAULT));
        byte[] keys = oaep.doFinal(wrapped);
        try {
            if (keys.length != 64) throw new Failure("pair");
            if (importing) {
                save(local, wrapped);
                incoming.delete();
                new File(directory, "public.der").delete();
            }
            cipher = new SealedBox(keys);
        } finally { Arrays.fill(keys, (byte)0); }
    }

    private Bundle relay(String method, String argument) throws Failure {
        if (!"task".equals(method) && !unlocked()) throw new Failure("locked");
        var pm = context.getPackageManager();
        if (pm.checkSignatures(context.getPackageName(), INFRA) != PackageManager.SIGNATURE_MATCH)
            throw new Failure("infra");
        Bundle result;
        try {
            synchronized (TRANSPORT) {
                result = context.getContentResolver().call(URI, method, argument, null);
            }
        }
        catch (SecurityException | IllegalArgumentException e) { throw new Failure("infra"); }
        if (result == null) throw new Failure("unconfirmed");
        if (result.containsKey("error")) throw new Failure(result.getString("error", "unconfirmed"));
        return result;
    }

    void join(long page) throws Exception {
        if (!relay("join", Long.toString(page)).getBoolean("joined")) throw new Failure("expired");
    }

    JSONObject request(JSONObject action) throws Exception {
        prepare();
        String id;
        do { id = UUID.randomUUID().toString().replace("-", ""); } while (id.startsWith("00000000"));
        return exchange(action, id, cipher, false);
    }

    /** The notification service holds only ephemeral keys for one already-authorized task. */
    static final class Ticket {
        final String prefix;
        private final SealedBox status;

        Ticket(JSONObject grant) throws Exception {
            prefix = grant.getString("prefix");
            if (!prefix.matches("00000000[0-9a-f]{8}")) throw new Failure("invalid");
            byte[] keys = Base64.getDecoder().decode(grant.getString("secret"));
            try { status = new SealedBox(keys); }
            finally { Arrays.fill(keys, (byte)0); }
        }

        String phase(Context context) throws Exception {
            String id = prefix + UUID.randomUUID().toString().replace("-", "").substring(16);
            var result = new Channel(context).exchange(new JSONObject().put("op","task"), id, status, true);
            return result.getString("phase");
        }
    }

    private JSONObject exchange(JSONObject action, String id, SealedBox key, boolean task) throws Exception {
        action.put("at", System.currentTimeMillis() / 1000);
        byte[] plaintext = action.toString().getBytes(StandardCharsets.UTF_8);
        if (plaintext.length > 19900) throw new Failure("large");
        String box = key.seal(id, plaintext);
        var frame = new JSONObject().put("request", id).put("box", box);
        String response = relay(task ? "task" : "exchange", frame.toString()).getString("box", "");
        if (response.isEmpty() || response.length() > (task ? 224 : 60000)
                || !task && !unlocked()) throw new Failure("unconfirmed");
        var data = new JSONObject(new String(key.open(id, response), StandardCharsets.UTF_8));
        if (!data.optBoolean("ok")) throw new Failure(data.optString("code", "unconfirmed"));
        return data;
    }
}
