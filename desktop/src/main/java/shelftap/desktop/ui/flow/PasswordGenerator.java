package shelftap.desktop.ui.flow;

import java.security.SecureRandom;

/**
 * Initial passwords for accounts created at the desk: 16 characters from A-Z a-z 2-9 without the look-alikes
 * {@code 0 O o 1 l I} (56 characters), at least one lower-case letter, upper-case letter and digit.
 */
public final class PasswordGenerator {
    public static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
    public static final int LENGTH = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordGenerator() {
    }

    public static String generate() {
        return generate(RANDOM);
    }

    /** {@code random} is a parameter for tests only; {@link SecureRandom#nextInt(int)} is unbiased (it rejects, not wraps). */
    static String generate(java.util.Random random) {
        while (true) {
            StringBuilder out = new StringBuilder(LENGTH);
            for (int i = 0; i < LENGTH; i++) {
                out.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            String pw = out.toString();
            if (pw.chars().anyMatch(Character::isLowerCase) && pw.chars().anyMatch(Character::isUpperCase)
                    && pw.chars().anyMatch(Character::isDigit)) {
                return pw;
            }
        }
    }
}
