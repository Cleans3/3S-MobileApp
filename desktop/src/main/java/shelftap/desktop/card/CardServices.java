package shelftap.desktop.card;

import java.util.Locale;

/**
 * Picks the {@link CardService} implementation: system property {@code shelftap.card}, else environment variable
 * {@code SHELFTAP_CARD}, one of {@code sim} (default, the real applet in jCardSim), {@code pcsc} (a PC/SC reader;
 * optional reader name filter in {@code shelftap.card.reader} / {@code SHELFTAP_CARD_READER}) or {@code fake}.
 */
public final class CardServices {
    private CardServices() {
    }

    public static CardService create() {
        String kind = setting("shelftap.card", "SHELFTAP_CARD");
        return create(kind == null ? "sim" : kind, setting("shelftap.card.reader", "SHELFTAP_CARD_READER"));
    }

    public static CardService create(String kind, String readerName) {
        return switch (kind.trim().toLowerCase(Locale.ROOT)) {
            case "sim" -> new JcardsimCardService();
            case "pcsc" -> new SmartcardioCardService(readerName);
            case "fake" -> new FakeCardService();
            default -> throw new IllegalArgumentException("shelftap.card phải là sim, pcsc hoặc fake, không phải: " + kind);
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
