package shelftap.server.cccd;

import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.InputStream;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

/** Loads the CSCA trust anchors of {@code shelftap.cccd.csca} (a resource pattern of PEM files). */
final class CscaCertificates {
    private CscaCertificates() {
    }

    static List<X509Certificate> load(String pattern) {
        List<X509Certificate> certificates = new ArrayList<>();
        try {
            CertificateFactory factory = CertificateFactory.getInstance("X.509", new BouncyCastleProvider());
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(pattern)) {
                try (InputStream in = resource.getInputStream()) {
                    factory.generateCertificates(in).forEach(c -> certificates.add((X509Certificate) c));
                }
            }
        } catch (IOException | CertificateException e) {
            throw new IllegalStateException("cannot read the CSCA certificates at " + pattern, e);
        }
        if (certificates.isEmpty()) {
            throw new IllegalStateException("no CSCA certificate at " + pattern);
        }
        return certificates;
    }
}
