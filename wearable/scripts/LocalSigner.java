import java.nio.file.*;
import java.security.*;
import java.util.Arrays;

// Local-only AIoT signer. Only the public certificate and signatures cross the
// process boundary. Neither the private key nor the password is exported to Node.
class LocalSigner {
    public static void main(String[] args) throws Exception {
        boolean release = args[0].equals("release");
        Path path = release ? Path.of(".signing/shibaba.p12")
            : Path.of(System.getProperty("user.home"), ".android", "debug.keystore");
        char[] password = (release ? Files.readString(Path.of(".signing/password")).trim()
            : com.android.builder.signing.DefaultSigningConfig.DEFAULT_PASSWORD).toCharArray();
        String alias = release ? "shibaba" : com.android.builder.signing.DefaultSigningConfig.DEFAULT_ALIAS;
        try {
            KeyStore ks = KeyStore.getInstance(path.toFile(), password);
            if (args[1].equals("cert")) {
                System.out.write(ks.getCertificate(alias).getEncoded());
            } else {
                Signature signer = Signature.getInstance("SHA256withRSA");
                signer.initSign((PrivateKey) ks.getKey(alias, password));
                signer.update(System.in.readAllBytes());
                System.out.write(signer.sign());
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }
}
