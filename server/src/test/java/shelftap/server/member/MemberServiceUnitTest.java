package shelftap.server.member;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The pure helpers behind staff search; runs without Docker. */
class MemberServiceUnitTest {
    @Test
    void aCccdIsMaskedToItsLastFourDigits() {
        assertEquals("********1234", MemberService.maskCccd("079204001234"));
        assertEquals("****", MemberService.maskCccd("123"));
        assertEquals("****", MemberService.maskCccd(null));
    }

    @Test
    void likeWildcardsAreEscaped() {
        assertEquals("a!%b!_c!!d", MemberService.escapeLike("a%b_c!d"));
        assertEquals("nguyễn", MemberService.escapeLike("nguyễn"));
    }
}
