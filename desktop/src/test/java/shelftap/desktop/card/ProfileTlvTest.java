package shelftap.desktop.card;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProfileTlvTest {
    static final Profile FULL = new Profile("M2026000123", "Nguyễn Văn An", LocalDate.of(2004, 5, 17),
            "001204012345", "0912345678", Profile.MemberType.STUDENT, LocalDate.of(2030, 12, 31));

    @Test
    void roundTrip() {
        byte[] padded = ProfileTlv.encode(FULL);
        assertEquals(0, padded.length % 16);
        assertEquals(FULL, ProfileTlv.decode(padded));
    }

    @Test
    void wireBytesMatchSpecSection6() {
        byte[] padded = ProfileTlv.encode(new Profile("AB", null, null, null, null, Profile.MemberType.STAFF, null));
        // 01 02 'A' 'B' 06 01 02, then 80 and zeros to 16
        byte[] expected = new byte[16];
        System.arraycopy(new byte[]{1, 2, 'A', 'B', 6, 1, 2, (byte) 0x80}, 0, expected, 0, 8);
        assertArrayEquals(expected, padded);
    }

    @Test
    void nullFieldsAreLeftOut() {
        Profile empty = new Profile(null, null, null, null, null, null, null);
        byte[] padded = ProfileTlv.encode(empty);
        assertEquals(16, padded.length);
        assertEquals(empty, ProfileTlv.decode(padded));
    }

    @Test
    void worstCaseFitsIn144Bytes() {
        Profile max = new Profile("0123456789abcdef", "ằ".repeat(21) + "a", LocalDate.of(2000, 1, 1),
                "012345678901", "+84912345678901", Profile.MemberType.PUBLIC, LocalDate.of(2031, 1, 1));
        byte[] padded = ProfileTlv.encode(max); // 138 bytes of TLV (§6)
        assertEquals(144, padded.length);
        assertEquals(max, ProfileTlv.decode(padded));
    }

    @Test
    void exactMultipleOf16StillGetsAPaddingBlock() {
        // 01 0E + 14 chars = 16 bytes of TLV -> 32 padded
        byte[] padded = ProfileTlv.encode(new Profile("ABCDEFGHIJKLMN", null, null, null, null, null, null));
        assertEquals(32, padded.length);
        assertEquals((byte) 0x80, padded[16]);
    }

    @Test
    void fieldLimitsAreEnforced() {
        assertThrows(IllegalArgumentException.class, () -> ProfileTlv.encode(
                new Profile("0123456789abcdefX", null, null, null, null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> ProfileTlv.encode(
                new Profile(null, "ằ".repeat(22), null, null, null, null, null))); // 66 bytes UTF-8
        assertThrows(IllegalArgumentException.class, () -> ProfileTlv.encode(
                new Profile(null, null, null, "12345678901A", null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> ProfileTlv.encode(
                new Profile(null, null, null, "0123456789012", null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> ProfileTlv.encode(
                new Profile(null, null, null, null, "0123456789012345", null, null)));
    }

    @Test
    void decodeRejectsBadPaddingAndLength() {
        assertThrows(CardException.class, () -> ProfileTlv.decode(new byte[16])); // no 80 marker
        assertThrows(CardException.class, () -> ProfileTlv.decode(new byte[15]));
        byte[] tooBig = new byte[208];
        tooBig[0] = (byte) 0x80;
        assertThrows(CardException.class, () -> ProfileTlv.decode(tooBig));
        byte[] truncated = new byte[16];
        truncated[0] = 1;
        truncated[1] = 10; // claims 10 bytes, only 1 before padding
        truncated[2] = 'A';
        truncated[3] = (byte) 0x80;
        assertThrows(CardException.class, () -> ProfileTlv.decode(truncated));
    }

    @Test
    void unknownTagsAreSkipped() {
        byte[] padded = Padding.pad(new byte[]{0x7F, 2, 9, 9, 1, 1, 'X'});
        assertEquals("X", ProfileTlv.decode(padded).memberCode());
    }

    @Test
    void memberCodeIsFirst16CharsOfMemberId() {
        assertEquals("3f2b8c1e-5d4a-4c", Profile.memberCodeOf("3f2b8c1e-5d4a-4c9e-9a1b-0c2d3e4f5a6b"));
        assertEquals("M1", Profile.memberCodeOf("M1"));
    }
}
