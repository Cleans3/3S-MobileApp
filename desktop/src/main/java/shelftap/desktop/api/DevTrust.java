package shelftap.desktop.api;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collection;

/**
 * TLS trust for the desktop client: the JDK's default CAs plus exactly one extra certificate, the dev server's
 * self-signed one ({@code server/dev-tls/shelftap-dev.crt}). Certificate-chain and host-name checks stay on: both
 * delegates are the JDK's own {@link X509ExtendedTrustManager}s, which check the host name against the certificate
 * whenever the connection asks for it (and {@link java.net.http.HttpClient} always asks).
 *
 * <p>With {@link SpkiPins} (S17) the chain must also match a pinned public key, whichever CA or extra certificate made
 * it trusted; a dev certificate used together with pins has to be pinned too.
 */
public final class DevTrust {
    private DevTrust() {
    }

    /** JDK defaults only. */
    public static SSLContext defaultsOnly() {
        try {
            return SSLContext.getDefault();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("no default TLS context", e);
        }
    }

    /**
     * JDK defaults plus the single certificate in {@code pem} (PEM or DER). Fails if the file holds more or less than
     * one certificate, so a swapped file cannot quietly widen trust.
     */
    public static SSLContext withExtraCertificate(Path pem) throws IOException {
        return create(pem, SpkiPins.NONE);
    }

    /**
     * The JDK's default CAs, plus the single certificate in {@code extraPem} when it is not null, and {@code pins}
     * on top of both when they are not empty.
     */
    public static SSLContext create(Path extraPem, SpkiPins pins) throws IOException {
        try {
            X509ExtendedTrustManager tm = trustManager(null);
            if (extraPem != null) {
                KeyStore extra = KeyStore.getInstance(KeyStore.getDefaultType());
                extra.load(null, null);
                extra.setCertificateEntry("shelftap-dev", readSingleCertificate(extraPem));
                tm = new EitherTrustManager(tm, trustManager(extra));
            }
            if (!pins.isEmpty()) {
                tm = new PinningTrustManager(tm, pins);
            }
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{tm}, null);
            return ctx;
        } catch (GeneralSecurityException e) {
            throw new IOException("cannot build TLS trust" + (extraPem == null ? "" : " from " + extraPem), e);
        }
    }

    static X509Certificate readSingleCertificate(Path file) throws IOException, CertificateException {
        try (InputStream in = Files.newInputStream(file)) {
            Collection<? extends Certificate> certs = CertificateFactory.getInstance("X.509").generateCertificates(in);
            if (certs.size() != 1) {
                throw new CertificateException(file + " must hold exactly one certificate, found " + certs.size());
            }
            return (X509Certificate) certs.iterator().next();
        }
    }

    private static X509ExtendedTrustManager trustManager(KeyStore store) throws GeneralSecurityException {
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(store);
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509ExtendedTrustManager x) {
                return x;
            }
        }
        throw new GeneralSecurityException("no X509ExtendedTrustManager");
    }

    /** Runs the delegate's full check, then requires a pinned public key in the chain or at its anchor. */
    private static final class PinningTrustManager extends X509ExtendedTrustManager {
        private final X509ExtendedTrustManager delegate;
        private final SpkiPins pins;

        PinningTrustManager(X509ExtendedTrustManager delegate, SpkiPins pins) {
            this.delegate = delegate;
            this.pins = pins;
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
            delegate.checkServerTrusted(chain, authType, engine);
            pins.check(chain, delegate.getAcceptedIssuers());
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
            delegate.checkServerTrusted(chain, authType, socket);
            pins.check(chain, delegate.getAcceptedIssuers());
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            delegate.checkServerTrusted(chain, authType);
            pins.check(chain, delegate.getAcceptedIssuers());
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
            throw new CertificateException("client certificates are not accepted");
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
            throw new CertificateException("client certificates are not accepted");
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("client certificates are not accepted");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return delegate.getAcceptedIssuers();
        }
    }

    /** Trusts a server when either delegate does; each delegate does the full chain and host-name check. */
    private static final class EitherTrustManager extends X509ExtendedTrustManager {
        private final X509ExtendedTrustManager first;
        private final X509ExtendedTrustManager second;

        EitherTrustManager(X509ExtendedTrustManager first, X509ExtendedTrustManager second) {
            this.first = first;
            this.second = second;
        }

        private interface Check {
            void run(X509ExtendedTrustManager tm) throws CertificateException;
        }

        private void either(Check check) throws CertificateException {
            try {
                check.run(first);
            } catch (CertificateException e) {
                try {
                    check.run(second);
                } catch (CertificateException e2) {
                    e2.addSuppressed(e);
                    throw e2;
                }
            }
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
            either(tm -> tm.checkServerTrusted(chain, authType, engine));
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
            either(tm -> tm.checkServerTrusted(chain, authType, socket));
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            either(tm -> tm.checkServerTrusted(chain, authType));
        }

        // This client never accepts client certificates.
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
            throw new CertificateException("client certificates are not accepted");
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
            throw new CertificateException("client certificates are not accepted");
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("client certificates are not accepted");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            X509Certificate[] a = first.getAcceptedIssuers();
            X509Certificate[] b = second.getAcceptedIssuers();
            X509Certificate[] all = Arrays.copyOf(a, a.length + b.length);
            System.arraycopy(b, 0, all, a.length, b.length);
            return all;
        }
    }
}
