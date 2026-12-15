package shelftap.desktop.api;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Throwaway self-signed server identities made with the JDK's keytool in a temp dir. */
final class TestTls {
    static final char[] PASSWORD = "test-only-pass".toCharArray();

    final Path keystore;
    final Path certPem;

    private TestTls(Path keystore, Path certPem) {
        this.keystore = keystore;
        this.certPem = certPem;
    }

    /** A new key pair and self-signed certificate with the given SAN, e.g. {@code dns:localhost,ip:127.0.0.1}. */
    static TestTls generate(Path dir, String name, String san) throws IOException, InterruptedException {
        Path ks = dir.resolve(name + ".p12");
        Path pem = dir.resolve(name + ".crt");
        String pass = new String(PASSWORD);
        keytool("-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA",
                "-dname", "CN=" + name, "-validity", "2", "-ext", "SAN=" + san,
                "-storetype", "PKCS12", "-keystore", ks.toString(), "-storepass", pass, "-keypass", pass);
        keytool("-exportcert", "-rfc", "-alias", "server", "-keystore", ks.toString(), "-storepass", pass,
                "-file", pem.toString());
        return new TestTls(ks, pem);
    }

    /**
     * What `server/scripts/dev-tls.sh` makes: a local CA (BasicConstraints CA:TRUE) and a server leaf signed by it. {@link #certPem}
     * is the CA certificate (what a client is given to trust), the keystore holds the leaf with its chain [leaf, CA].
     */
    static TestTls generateCaSigned(Path dir, String name, String san) throws IOException, InterruptedException {
        Path caKs = dir.resolve(name + "-ca.p12");
        Path ks = dir.resolve(name + ".p12");
        Path pem = dir.resolve(name + "-ca.crt");
        Path csr = dir.resolve(name + ".csr");
        Path leaf = dir.resolve(name + "-leaf.crt");
        Path chain = dir.resolve(name + "-chain.pem");
        String pass = new String(PASSWORD);
        keytool("-genkeypair", "-alias", "ca", "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA",
                "-dname", "CN=" + name + " CA", "-validity", "2", "-ext", "BasicConstraints:critical=ca:true",
                "-ext", "KeyUsage:critical=keyCertSign,cRLSign",
                "-storetype", "PKCS12", "-keystore", caKs.toString(), "-storepass", pass, "-keypass", pass);
        keytool("-exportcert", "-rfc", "-alias", "ca", "-keystore", caKs.toString(), "-storepass", pass, "-file", pem.toString());
        keytool("-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA",
                "-dname", "CN=localhost", "-validity", "2",
                "-storetype", "PKCS12", "-keystore", ks.toString(), "-storepass", pass, "-keypass", pass);
        keytool("-certreq", "-alias", "server", "-keystore", ks.toString(), "-storepass", pass, "-file", csr.toString());
        keytool("-gencert", "-rfc", "-alias", "ca", "-keystore", caKs.toString(), "-storepass", pass,
                "-infile", csr.toString(), "-outfile", leaf.toString(), "-validity", "2",
                "-ext", "BasicConstraints:critical=ca:false", "-ext", "KeyUsage:critical=digitalSignature",
                "-ext", "ExtendedKeyUsage=serverAuth", "-ext", "SAN=" + san);
        Files.writeString(chain, Files.readString(leaf) + Files.readString(pem));
        keytool("-importcert", "-noprompt", "-alias", "server", "-keystore", ks.toString(), "-storepass", pass,
                "-keypass", pass, "-file", chain.toString());
        return new TestTls(ks, pem);
    }

    SSLContext serverContext() throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystore)) {
            store.load(in, PASSWORD);
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(store, PASSWORD);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return ctx;
    }

    private static void keytool(String... args) throws IOException, InterruptedException {
        String exe = System.getProperty("os.name").toLowerCase().contains("win") ? "keytool.exe" : "keytool";
        List<String> cmd = new java.util.ArrayList<>();
        cmd.add(Path.of(System.getProperty("java.home"), "bin", exe).toString());
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        byte[] out = p.getInputStream().readAllBytes();
        if (!p.waitFor(60, TimeUnit.SECONDS) || p.exitValue() != 0) {
            throw new IOException("keytool failed: " + new String(out));
        }
    }
}
