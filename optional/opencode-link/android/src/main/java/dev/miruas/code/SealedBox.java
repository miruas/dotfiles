package dev.miruas.code;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Independent directional keys, fresh 96-bit initialization vectors and a bound request ID. */
final class SealedBox {
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec outgoing, incoming;

    SealedBox(byte[] keys) {
        if (keys.length != 64) throw new IllegalArgumentException();
        outgoing = new SecretKeySpec(keys, 0, 32, "AES");
        incoming = new SecretKeySpec(keys, 32, 32, "AES");
    }

    String seal(String id, byte[] data) throws GeneralSecurityException {
        byte[] iv = new byte[12];
        random.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, outgoing, new GCMParameterSpec(128, iv));
        cipher.updateAAD(id.getBytes(StandardCharsets.US_ASCII));
        byte[] sealed = cipher.doFinal(data);
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + sealed.length).put(iv).put(sealed).array());
    }

    byte[] open(String id, String encoded) throws GeneralSecurityException {
        byte[] box = Base64.getDecoder().decode(encoded);
        if (box.length < 28) throw new GeneralSecurityException("Incomplete response");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, incoming, new GCMParameterSpec(128, box, 0, 12));
        cipher.updateAAD(id.getBytes(StandardCharsets.US_ASCII));
        return cipher.doFinal(box, 12, box.length - 12);
    }
}
