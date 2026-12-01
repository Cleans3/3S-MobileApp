package shelftap.desktop.tag;

import java.util.Locale;

/**
 * Picks the {@link TagReader} implementation: system property {@code shelftap.tag}, else environment variable
 * {@code SHELFTAP_TAG}, one of {@code sim} (default, dialog with sample tags and manual entry) or {@code pcsc}
 * (hardware reader via {@code javax.smartcardio}; optional reader filter in {@code shelftap.tag.reader} /
 * {@code SHELFTAP_TAG_READER}).
 */
public final class TagReaders {
    private TagReaders() {
    }

    public static TagReader create() {
        String kind = setting("shelftap.tag", "SHELFTAP_TAG");
        return create(kind == null ? "sim" : kind, setting("shelftap.tag.reader", "SHELFTAP_TAG_READER"));
    }

    public static TagReader create(String kind, String readerName) {
        return switch (kind.trim().toLowerCase(Locale.ROOT)) {
            case "sim" -> new SimulatedTagReader();
            case "pcsc" -> new PcscTagReader(readerName);
            default -> throw new IllegalArgumentException("shelftap.tag phải là sim hoặc pcsc, không phải: " + kind);
        };
    }

    private static String setting(String property, String env) {
        String v = System.getProperty(property);
        if (v == null || v.isBlank()) {
            v = System.getenv(env);
        }
        return v == null || v.isBlank() ? null : v;
    }
}
