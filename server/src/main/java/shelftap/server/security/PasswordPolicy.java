package shelftap.server.security;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * What a new password may not be (NIST SP 800-63B-4 section 3.1.1.2, ASVS 6.2). There are no composition rules and no
 * expiry; length is checked by the request (8 to 128, a project decision: NIST asks 15 for a single-factor password, see
 * security/README.md). A password is refused when, ignoring case, spaces and punctuation,
 * it is on the list of common passwords ({@code common-passwords.txt}), a trivial pattern (one character, a short block
 * repeated, a run of consecutive characters, a stretch of keyboard), or contains context-specific words: "shelftap", the
 * part of the email before the @, or a word of the member's name. The reason is returned so the member can choose another.
 */
public final class PasswordPolicy {
    private static final Set<String> COMMON = load();
    /** Letters and digits a password must keep once case, spaces and punctuation are ignored. */
    private static final int MIN_SIGNIFICANT = 8;
    private static final String KEYBOARD = "qwertyuiopasdfghjklzxcvbnm1234567890";

    private PasswordPolicy() {
    }

    /** Null when the password is acceptable, else a short reason. */
    public static String refusal(String password, String email, String fullName) {
        String n = normalise(password);
        // The request already guarantees 8 raw characters; this is the same 8 counted on letters and digits only, so "ab-cd-ef" is
        // refused here with this reason (returned to the user) instead of passing as a pattern-free but nearly empty password.
        if (n.length() < MIN_SIGNIFICANT) {
            return "too short once spaces and punctuation are ignored";
        }
        if (COMMON.contains(n)) {
            return "it is a common password";
        }
        if (allSame(n) || repeatsShortBlock(n) || isRun(n) || inKeyboard(n)) {
            return "it is a repeating or sequential pattern";
        }
        if (n.contains("shelftap")) {
            return "it contains the name of the service";
        }
        String local = email == null ? "" : normalise(email.split("@", 2)[0]);
        if (local.length() >= 4 && n.contains(local)) {
            return "it contains your email name";
        }
        if (fullName != null) {
            for (String word : fullName.split("\\s+")) {
                String w = normalise(word);
                if (w.length() >= 4 && n.contains(w)) {
                    return "it contains your name";
                }
            }
        }
        return null;
    }

    /** Lower case, accents removed, letters and digits only: "Pass-Word 1234" and "password1234" are the same password. */
    static String normalise(String s) {
        String folded = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replace('\u0111', 'd').replace('\u0110', 'D').toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        folded.codePoints().filter(Character::isLetterOrDigit).forEach(out::appendCodePoint);
        return out.toString();
    }

    private static boolean allSame(String n) {
        return n.chars().distinct().count() == 1;
    }

    /** A block of one to four characters repeated to fill the password. */
    private static boolean repeatsShortBlock(String n) {
        for (int period = 1; period <= 4; period++) {
            if (n.length() % period == 0 || n.length() > period) {
                boolean all = true;
                for (int i = period; i < n.length() && all; i++) {
                    all = n.charAt(i) == n.charAt(i - period);
                }
                if (all) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Every character one more or one less than the one before (digits wrap from 9 to 0): abcdefgh, 987654321. */
    private static boolean isRun(String n) {
        int step = n.charAt(1) - n.charAt(0);
        if (step != 1 && step != -1) {
            return false;
        }
        for (int i = 1; i < n.length(); i++) {
            int d = n.charAt(i) - n.charAt(i - 1);
            boolean wrap = Character.isDigit(n.charAt(i)) && Character.isDigit(n.charAt(i - 1)) && Math.abs(d) == 9;
            if (d != step && !(wrap && d == -9 * step)) {
                return false;
            }
        }
        return true;
    }

    private static boolean inKeyboard(String n) {
        return KEYBOARD.contains(n) || new StringBuilder(KEYBOARD).reverse().toString().contains(n);
    }

    private static Set<String> load() {
        Set<String> set = new HashSet<>();
        try (InputStream in = PasswordPolicy.class.getResourceAsStream("/common-passwords.txt")) {
            if (in == null) {
                throw new IllegalStateException("common-passwords.txt is missing");
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String n = normalise(line);
                    if (!line.startsWith("#") && !n.isEmpty()) {
                        set.add(n);
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return set;
    }
}
