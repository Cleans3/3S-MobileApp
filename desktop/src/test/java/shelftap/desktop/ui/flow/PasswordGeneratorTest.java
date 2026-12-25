package shelftap.desktop.ui.flow;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordGeneratorTest {
    @Test
    void alphabetHasNoLookAlikes() {
        assertEquals(56, PasswordGenerator.ALPHABET.length());
        assertEquals(56, PasswordGenerator.ALPHABET.chars().distinct().count());
        for (char c : "0Oo1lI".toCharArray()) {
            assertFalse(PasswordGenerator.ALPHABET.indexOf(c) >= 0, "look-alike " + c);
        }
    }

    @Test
    void makes16AlphabetCharactersWithEachClassAndPassesTheClientPolicy() {
        for (int i = 0; i < 500; i++) {
            String pw = PasswordGenerator.generate();
            assertEquals(16, pw.length());
            assertTrue(pw.chars().allMatch(c -> PasswordGenerator.ALPHABET.indexOf(c) >= 0), pw);
            assertTrue(pw.chars().anyMatch(Character::isLowerCase), pw);
            assertTrue(pw.chars().anyMatch(Character::isUpperCase), pw);
            assertTrue(pw.chars().anyMatch(Character::isDigit), pw);
            assertEquals(null, StaffForm.passwordProblem(pw));
            assertTrue(MemberForm.problems(new shelftap.desktop.api.NewMember("A B", "a@x.test",
                    java.time.LocalDate.of(2000, 1, 1), "012345678901", "0912345678", java.util.List.of("STUDENT"), pw),
                    java.time.LocalDate.of(2026, 12, 16)).isEmpty(), pw);
        }
    }

    @Test
    void differsBetweenCalls() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            seen.add(PasswordGenerator.generate());
        }
        assertEquals(50, seen.size());
    }

    @Test
    void retriesUntilEveryClassIsPresent() {
        // A source that first yields only lower-case letters must not be accepted as is.
        Random lowerFirst = new Random() {
            private int calls;

            @Override
            public int nextInt(int bound) {
                calls++;
                return calls <= 16 ? 24 + (calls % 24) : (calls * 13) % bound; // 24.. = lower-case block, then mixed
            }
        };
        String pw = PasswordGenerator.generate(lowerFirst);
        assertTrue(pw.chars().anyMatch(Character::isUpperCase) && pw.chars().anyMatch(Character::isDigit), pw);
    }
}
