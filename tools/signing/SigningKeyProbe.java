import java.io.Console;
import java.io.File;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.UnrecoverableKeyException;
import java.util.Arrays;
import java.util.HexFormat;

/** Check a private key and its pinned certificate without exporting either. */
final class SigningKeyProbe {
    public static void main(String[] args) throws Exception {
        Console console = System.console();
        if (console == null) throw new IllegalStateException("Use an interactive terminal for setup");
        String label = args[0];
        char[] secret = console.readPassword("%s keystore password: ", label);
        if (secret == null || secret.length == 0) throw new IllegalArgumentException("Password required");
        try {
            KeyStore store = KeyStore.getInstance(new File(args[1]), secret);
            String alias = args[2];
            if (alias.isEmpty()) {
                var entries = store.aliases();
                while (entries.hasMoreElements()) {
                    String candidate = entries.nextElement();
                    if (!store.isKeyEntry(candidate)) continue;
                    if (!alias.isEmpty()) {
                        throw new IllegalArgumentException("Multiple keys for " + label
                                + ". Set HYBRID_ALIAS_PREFIX.");
                    }
                    alias = candidate;
                }
            }
            if (!store.isKeyEntry(alias)) throw new IllegalArgumentException("Missing key for " + label);
            byte[] encoded = store.getCertificate(alias).getEncoded();
            String pin = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded));
            if (!pin.equals(args[3])) throw new IllegalArgumentException("Wrong certificate for " + label);
            try {
                if (store.getKey(alias, secret) instanceof PrivateKey) return;
            } catch (UnrecoverableKeyException differentPassword) {
                Arrays.fill(secret, '\0');
                secret = console.readPassword("%s private key password: ", label);
                if (secret != null && secret.length > 0 && store.getKey(alias, secret) instanceof PrivateKey) return;
            }
            throw new IllegalArgumentException("Cannot unlock " + label);
        } finally {
            if (secret != null) Arrays.fill(secret, '\0');
        }
    }
}
