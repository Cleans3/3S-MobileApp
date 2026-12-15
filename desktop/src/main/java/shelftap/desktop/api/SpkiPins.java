package shelftap.desktop.api;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * SPKI certificate pins, in the format of the Android client's {@code CertificatePinner} (S17): {@code sha256/<base64>} of
 * the DER SubjectPublicKeyInfo, comma separated. A server is accepted when any certificate of its chain, or the trust
 * anchor that signed the last one, matches a pin (so both leaf and CA pins work, as in OkHttp). An empty set pins nothing.
 */
public final class SpkiPins {
    public static final SpkiPins NONE = new SpkiPins(Set.of());

    private static final String PREFIX = "sha256/";

    private final Set<String> pins;

    private SpkiPins(Set<String> pins) {
        this.pins = pins;
    }

    /**
     * Parses a comma separated list; null or blank gives {@link #NONE}.
     *
     * @throws IllegalArgumentException when an entry is not {@code sha256/} plus the Base64 of 32 bytes. A typo must stop
     *                                  the app, never silently turn pinning off.
     */
    public static SpkiPins parse(String list) {
        if (list == null || list.isBlank()) {
            return NONE;
        }
        Set<String> out = new LinkedHashSet<>();
        for (String raw : list.split(",")) {
            String pin = raw.strip();
            if (pin.isEmpty()) {
                continue;
            }
            if (!pin.startsWith(PREFIX)) {
                throw new IllegalArgumentException("Mỗi pin phải có dạng sha256/<base64>: " + pin);
            }
            try {
                if (Base64.getDecoder().decode(pin.substring(PREFIX.length())).length != 32) {
                    throw new IllegalArgumentException("Pin phải là SHA-256 (32 byte): " + pin);
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Pin không phải Base64 hợp lệ của SHA-256: " + pin, e);
            }
            out.add(pin);
        }
        return out.isEmpty() ? NONE : new SpkiPins(Set.copyOf(out));
    }

    public boolean isEmpty() {
        return pins.isEmpty();
    }

    public int size() {
        return pins.size();
    }

    /** {@code sha256/<base64>} of the certificate's SubjectPublicKeyInfo. */
    public static String pinOf(X509Certificate cert) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded());
            return PREFIX + Base64.getEncoder().encodeToString(hash);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Fails unless a pin matches the chain or the anchor above it. Call only after the chain itself was validated;
     * {@code anchors} are the trust manager's accepted issuers.
     */
    public void check(X509Certificate[] chain, X509Certificate[] anchors) throws CertificateException {
        if (pins.isEmpty()) {
            return;
        }
        if (chain == null || chain.length == 0) {
            throw new CertificateException("empty certificate chain");
        }
        List<X509Certificate> candidates = new ArrayList<>(List.of(chain));
        X509Certificate last = chain[chain.length - 1];
        for (X509Certificate anchor : anchors == null ? new X509Certificate[0] : anchors) {
            if (anchor.getSubjectX500Principal().equals(last.getIssuerX500Principal())) {
                try {
                    last.verify(anchor.getPublicKey());
                    candidates.add(anchor);
                } catch (GeneralSecurityException ignored) {
                    // same name, other key: not the issuer
                }
            }
        }
        for (X509Certificate c : candidates) {
            if (pins.contains(pinOf(c))) {
                return;
            }
        }
        throw new CertificateException("server certificate matches none of the pinned public keys");
    }
}
