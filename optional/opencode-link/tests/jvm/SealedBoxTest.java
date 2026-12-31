package dev.miruas.code;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

public final class SealedBoxTest {
    private static void rejected(SealedBox box, String id, String encrypted) {
        try {
            box.open(id, encrypted);
            throw new AssertionError("Unexpected acceptance");
        } catch (GeneralSecurityException expected) { }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--interop")) {
            var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII));
            var sender = new SealedBox(Base64.getDecoder().decode(in.readLine()));
            String request = in.readLine();
            System.out.println(sender.seal(request, Base64.getDecoder().decode(in.readLine())));
            System.out.println(Base64.getEncoder().encodeToString(sender.open(request, in.readLine())));
            return;
        }

        byte[] keys = new byte[64];
        new SecureRandom().nextBytes(keys);
        byte[] reversed = new byte[64];
        System.arraycopy(keys, 32, reversed, 0, 32);
        System.arraycopy(keys, 0, reversed, 32, 32);
        String request = "9".repeat(32);
        var sender = new SealedBox(keys);
        var receiver = new SealedBox(reversed);
        byte[] text = "İstanbul · desktop".getBytes(StandardCharsets.UTF_8);
        String first = sender.seal(request, text);
        assert !first.equals(sender.seal(request, text));
        assert Arrays.equals(text, receiver.open(request, first));
        rejected(sender, request, first);
        rejected(receiver, "8".repeat(32), first);
        byte[] bytes = Base64.getDecoder().decode(first);
        bytes[bytes.length - 1] ^= 1;
        rejected(receiver, request, Base64.getEncoder().encodeToString(bytes));
        rejected(receiver, request, "AA==");
        System.out.println("OpenCode Link encryption checks passed.");
    }
}
