package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.member.Member;
import shelftap.server.member.PiiCipher;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The CCCD is never stored in plaintext: the row holds AES-GCM ciphertext and an HMAC blind index, and the API still sees the number. */
class CccdAtRestTest extends IntegrationTest {
    @Autowired
    PiiCipher pii;

    @Test
    void theTableHasNoPlaintextCccdColumn() {
        assertEquals(0L, jdbc.sql("select count(*) from information_schema.columns where table_name = 'member' and column_name = 'cccd'")
                .query(Long.class).single());
    }

    @Test
    void aSavedCccdIsCiphertextAndIndexInTheRowAndTheNumberThroughTheEntity() {
        Member m = newMemberEntity();
        byte[] stored = jdbc.sql("select cccd_enc from member where id = :id").param("id", m.id).query(byte[].class).single();
        byte[] idx = jdbc.sql("select cccd_idx from member where id = :id").param("id", m.id).query(byte[].class).single();
        byte[] digits = m.cccd.getBytes(StandardCharsets.US_ASCII);
        assertFalse(contains(stored, digits), "no plaintext CCCD inside the stored value");
        assertEquals(1 + 12 + 12 + 16, stored.length, "version, IV, 12 digits, GCM tag");
        assertArrayEquals(pii.index(m.cccd), idx);
        assertEquals(m.cccd, members.findById(m.id).orElseThrow().cccd);
    }

    @Test
    void theSameCccdEncryptsDifferentlyEachTimeButIndexesTheSame() {
        assertFalse(Arrays.equals(pii.encrypt("012345678901"), pii.encrypt("012345678901")), "a fresh IV each time");
        assertArrayEquals(pii.index("012345678901"), pii.index("012345678901"));
        assertEquals("012345678901", pii.decrypt(pii.encrypt("012345678901")));
    }

    @Test
    void aCccdRegisteredTwiceIsRefused() throws Exception {
        Session staffer = staffLogin(newStaff(shelftap.server.member.Staff.Role.LIBRARIAN));
        Member existing = newMemberEntity();
        Res again = post("/api/members", Map.of("fullName", "Hai Lần", "email", "twice-" + randomHex(4) + "@shelftap.test",
                "dateOfBirth", "2001-02-03", "cccd", existing.cccd, "phone", "+84912000999", "memberType", "PUBLIC",
                "initialPassword", "a long initial password"), staffer.access());
        assertEquals("VALIDATION_FAILED", again.code());
    }

    @Test
    void aStaffEditFindsAnotherMembersCccdByItsIndexAndReindexesTheNewOne() throws Exception {
        Session staffer = staffLogin(newStaff(shelftap.server.member.Staff.Role.LIBRARIAN));
        Member a = newMemberEntity();
        Member b = newMemberEntity();
        assertTrue(members.existsByCccdIdxAndIdNot(pii.index(b.cccd), a.id), "b's CCCD is taken for a");
        assertFalse(members.existsByCccdIdxAndIdNot(pii.index(a.cccd), a.id), "a's own CCCD is not a conflict");

        String fresh = StaffMemberTest.uniqueCccd();
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("fullName", a.fullName);
        body.put("email", a.email);
        body.put("dateOfBirth", a.dateOfBirth.toString());
        body.put("cccd", fresh);
        body.put("phone", a.phone);
        body.put("memberType", a.memberType().name());
        assertEquals(200, put("/api/members/" + a.id, body, staffer.access()).status());
        byte[] idx = jdbc.sql("select cccd_idx from member where id = :id").param("id", a.id).query(byte[].class).single();
        assertArrayEquals(pii.index(fresh), idx, "the index follows an edited CCCD");
        assertTrue(members.existsByCccdIdxAndIdNot(pii.index(fresh), b.id));

        body.put("cccd", b.cccd);
        Res taken = put("/api/members/" + a.id, body, staffer.access());
        assertEquals(409, taken.status());
        assertEquals(fresh, members.findById(a.id).orElseThrow().cccd, "the refused edit changed nothing");
    }

    private Member newMemberEntity() {
        Account a = newMember();
        Member m = members.findById(a.id()).orElseThrow();
        assertNotNull(m.cccd);
        return m;
    }

    private static boolean contains(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
