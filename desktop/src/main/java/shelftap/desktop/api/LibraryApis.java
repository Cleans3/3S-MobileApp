package shelftap.desktop.api;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Picks and configures the {@link LibraryApi}. Each setting is a system property, else an environment variable:
 * <ul>
 *   <li>{@code shelftap.api} / {@code SHELFTAP_API}: {@code http} (default) or {@code fake}.</li>
 *   <li>{@code shelftap.api.url} / {@code SHELFTAP_API_URL}: server base URL, default {@value #DEFAULT_URL}; https only.</li>
 *   <li>{@code shelftap.api.cert} / {@code SHELFTAP_API_CERT}: PEM of the one extra certificate to trust (the dev
 *       server's self-signed one). Without this setting, {@value #DEFAULT_CERT} is looked up from the working
 *       directory and up to two parents (so it works from the repo root and from {@code desktop/}), but only when the
 *       server URL is a loopback host: a found file never widens trust for a remote server. A missing file means JDK
 *       default CAs only; a file that is not exactly one certificate is an error.</li>
 *   <li>{@code shelftap.api.pins} / {@code SHELFTAP_API_PINS}: comma separated SPKI pins ({@code sha256/<base64>}, the
 *       same list as the Android client) the server certificate must match, on top of normal trust. Unset: no
 *       pinning. A malformed entry stops the start-up. A dev certificate used with pins must be pinned as well.</li>
 * </ul>
 */
public final class LibraryApis {
    public static final String DEFAULT_URL = "https://localhost:8443";
    public static final String DEFAULT_CERT = "server/dev-tls/shelftap-dev.crt";

    private static final System.Logger LOG = System.getLogger(LibraryApis.class.getName());

    private LibraryApis() {
    }

    public static LibraryApi create() {
        String kind = setting("shelftap.api", "SHELFTAP_API");
        return switch (kind == null ? "http" : kind.trim().toLowerCase(Locale.ROOT)) {
            case "http" -> http();
            case "fake" -> new FakeLibraryApi();
            default -> throw new IllegalArgumentException("shelftap.api phải là http hoặc fake, không phải: " + kind);
        };
    }

    /** Creates the matching {@link MemberSession} for the given {@link LibraryApi} (reusing TLS trust or fake store). */
    public static MemberSession createMemberSession(LibraryApi api) {
        if (api instanceof FakeLibraryApi fake) {
            return new FakeMemberSession(fake);
        }
        if (api instanceof HttpLibraryApi http) {
            return http.newMemberSession();
        }
        return http().newMemberSession();
    }

    /** {@link HttpLibraryApi} from the URL and certificate settings. */
    public static HttpLibraryApi http() {
        String url = setting("shelftap.api.url", "SHELFTAP_API_URL");
        URI base = URI.create(url == null ? DEFAULT_URL : url.trim());
        Path cert = certPath(base);
        SpkiPins pins = SpkiPins.parse(setting("shelftap.api.pins", "SHELFTAP_API_PINS"));
        if (cert == null && pins.isEmpty()) {
            LOG.log(System.Logger.Level.INFO, "No dev certificate found; trusting the JDK default CAs only");
            return new HttpLibraryApi(base, DevTrust.defaultsOnly());
        }
        try {
            return new HttpLibraryApi(base, DevTrust.create(cert, pins));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load the API certificate " + cert + ": " + e.getMessage(), e);
        }
    }

    /** The configured certificate if it exists, else (for a loopback server only) the default one if found, else null. */
    static Path certPath(URI base) {
        String configured = setting("shelftap.api.cert", "SHELFTAP_API_CERT");
        if (configured != null) {
            Path p = Path.of(configured.trim());
            if (Files.isRegularFile(p)) {
                return p;
            }
            LOG.log(System.Logger.Level.WARNING, "API certificate {0} not found; trusting the JDK default CAs only", p);
            return null;
        }
        if (!isLoopback(base.getHost())) {
            return null;
        }
        Path dir = Path.of("").toAbsolutePath();
        for (int up = 0; up <= 2 && dir != null; up++, dir = dir.getParent()) {
            Path p = dir.resolve(DEFAULT_CERT);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }

    static boolean isLoopback(String host) {
        return host != null && (host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
    }

    private static String setting(String property, String env) {
        String v = System.getProperty(property);
        if (v == null || v.isBlank()) {
            v = System.getenv(env);
        }
        return v == null || v.isBlank() ? null : v;
    }
}
