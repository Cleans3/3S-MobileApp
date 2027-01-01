package shelftap.desktop.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PinRulesTest {

    @ParameterizedTest
    @ValueSource(strings = {"482913", "703154", "112233", "135790", "123457", "098765", "901234"})
    void acceptsOrdinaryPins(String pin) {
        assertNull(PinRules.problem(pin));
    }

    @ParameterizedTest
    @ValueSource(strings = {"000000", "111111", "777777", "999999"})
    void rejectsOneDigitSixTimes(String pin) {
        assertEquals(PinRules.SAME_DIGIT, PinRules.problem(pin));
    }

    @ParameterizedTest
    @ValueSource(strings = {"012345", "123456", "234567", "456789", "987654", "876543", "543210"})
    void rejectsStraightRuns(String pin) {
        assertEquals(PinRules.STRAIGHT_RUN, PinRules.problem(pin));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "12345", "1234567", "12a456", " 48291", "４８２９１３"})
    void rejectsAnythingButSixAsciiDigits(String pin) {
        assertEquals(PinRules.NOT_SIX_DIGITS, PinRules.problem(pin));
    }

    @Test
    void rejectsNull() {
        assertEquals(PinRules.NOT_SIX_DIGITS, PinRules.problem(null));
    }

    @Test
    void repeatMustMatch() {
        assertNull(PinRules.problem("482913", "482913"));
        assertEquals(PinRules.MISMATCH, PinRules.problem("482913", "482914"));
        assertEquals(PinRules.STRAIGHT_RUN, PinRules.problem("123456", "123456"));
    }

    @Test
    void requireThrowsWithReason() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> PinRules.require("123456"));
        assertEquals(PinRules.STRAIGHT_RUN, e.getMessage());
    }
}
