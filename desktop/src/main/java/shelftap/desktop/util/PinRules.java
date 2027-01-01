package shelftap.desktop.util;

/**
 * Weak-PIN check the desktop runs before sending a new PIN to the card (smart-card/card-spec.md §3,
 * smart-card/mo-ta-bai-toan.md §6). Used at issue, change PIN and reset PIN; never on VERIFY, where any 6-digit PIN
 * must reach the card so it counts the try.
 *
 * <p>Rejected: anything that is not exactly 6 ASCII digits; one digit six times ({@code 000000}, {@code 777777});
 * a straight ascending or descending run ({@code 012345}, {@code 123456}, {@code 234567}, {@code 987654},
 * {@code 543210}).
 */
public final class PinRules {
    public static final int LENGTH = 6;

    public static final String NOT_SIX_DIGITS = "PIN phải gồm đúng 6 chữ số.";
    public static final String SAME_DIGIT = "PIN không được gồm 6 chữ số giống nhau (ví dụ 000000, 111111).";
    public static final String STRAIGHT_RUN = "PIN không được là dãy số liên tiếp tăng hoặc giảm (ví dụ 123456, 987654).";
    public static final String MISMATCH = "Hai lần nhập PIN không khớp.";

    private PinRules() {
    }

    /** True if {@code pin} is exactly 6 ASCII digits (what the card accepts at all). */
    public static boolean isSixDigits(String pin) {
        if (pin == null || pin.length() != LENGTH) {
            return false;
        }
        for (int i = 0; i < LENGTH; i++) {
            char c = pin.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /** Vietnamese reason why {@code pin} may not be chosen as a new PIN, or null if it is acceptable. */
    public static String problem(String pin) {
        if (!isSixDigits(pin)) {
            return NOT_SIX_DIGITS;
        }
        boolean same = true;
        boolean up = true;
        boolean down = true;
        for (int i = 1; i < LENGTH; i++) {
            int step = pin.charAt(i) - pin.charAt(i - 1);
            same &= step == 0;
            up &= step == 1;
            down &= step == -1;
        }
        if (same) {
            return SAME_DIGIT;
        }
        if (up || down) {
            return STRAIGHT_RUN;
        }
        return null;
    }

    /** Like {@link #problem(String)}, and also checks that the second entry matches the first. */
    public static String problem(String pin, String repeat) {
        String p = problem(pin);
        if (p != null) {
            return p;
        }
        return pin.equals(repeat) ? null : MISMATCH;
    }

    /**
     * The default PIN of every new card and of a forgotten-PIN reset (card-spec v3 §3). It is public knowledge, which
     * is why the card refuses everything PIN-protected until the member changes it, and why {@link #problem(String)}
     * rejects it as a chosen PIN.
     */
    public static final String DEFAULT_PIN = "000000";

    /** Like {@link #require(String)}, but the default PIN is allowed: for issue and reset only. */
    public static void requireIssuable(String pin) {
        if (!DEFAULT_PIN.equals(pin)) {
            require(pin);
        }
    }

    /** Throws {@link IllegalArgumentException} with the Vietnamese reason if {@code pin} is not acceptable. */
    public static void require(String pin) {
        String p = problem(pin);
        if (p != null) {
            throw new IllegalArgumentException(p);
        }
    }
}
