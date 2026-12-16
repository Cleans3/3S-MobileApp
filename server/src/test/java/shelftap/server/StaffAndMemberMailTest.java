package shelftap.server;

import org.junit.jupiter.api.Test;
import shelftap.server.member.Staff;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Staff-side creation: email required, the initial password is mailed, and a failed mail is reported, not fatal. */
class StaffAndMemberMailTest extends IntegrationTest {
    static final String STRONG = "an unremarkable sentence 42";
    Session admin;
    Session librarian;

    @org.junit.jupiter.api.BeforeEach
    void sessions() throws Exception {
        admin = staffLogin(newStaff(Staff.Role.ADMIN));
        librarian = staffLogin(newStaff(Staff.Role.LIBRARIAN));
    }

    Res createStaff(String username, String email, String password) throws Exception {
        return post("/api/staff", email == null ? Map.of("username", username, "password", password, "role", "LIBRARIAN")
                : Map.of("username", username, "email", email, "password", password, "role", "LIBRARIAN"), admin.access());
    }

    Res createMember(String email, String password) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.<String, Object>of("fullName", "Mail Test", "dateOfBirth", "2003-03-03",
                "cccd", String.valueOf(600_000_000_000L + Math.abs(RANDOM.nextLong() % 99_999_999_999L)), "phone", "0933444555",
                "memberType", "STUDENT", "initialPassword", password));
        if (email != null) {
            body.put("email", email);
        }
        return post("/api/members", body, librarian.access());
    }

    @Test
    void aStaffAccountNeedsAnEmailAndGetsItsPasswordByMail() throws Exception {
        String name = "mail-" + randomHex(4);
        String email = "Mail-" + randomHex(4) + "@Test.Example";
        assertEquals("VALIDATION_FAILED", createStaff(name, null, STRONG).code());
        assertEquals("VALIDATION_FAILED", createStaff(name, "not-an-email", STRONG).code());
        assertEquals("VALIDATION_FAILED", createStaff(name, "", STRONG).code());

        Res res = createStaff(name, email, STRONG);
        assertEquals(201, res.status(), res.body().toString());
        assertEquals(true, res.body().get("emailSent").asBoolean());
        assertEquals(email, res.body().get("email").asString());
        assertEquals(name, res.body().get("username").asString());
        CapturingMailer.Sent mail = mailer.last(email);
        assertNotNull(mail);
        assertTrue(mail.text().contains(STRONG), "the mail carries the initial password");
        assertTrue(mail.text().contains(name));
        assertTrue(mail.text().contains("đổi mật khẩu"), "and says it must be changed at first login");

        Res list = get("/api/staff", admin.access());
        boolean listed = false;
        for (var item : list.body()) {
            if (name.equals(item.get("username").asString())) {
                assertEquals(email, item.get("email").asString());
                listed = true;
            }
        }
        assertTrue(listed);
        Session fresh = new Session(post("/api/staff/login", Map.of("username", name, "password", STRONG, "deviceId", UUID.randomUUID().toString()), null)
                .body().get("accessToken").asString(), null, null, null);
        assertEquals(email, get("/api/staff/me", fresh.access()).body().get("email").asString());
    }

    @Test
    void aStaffEmailIsUniqueCaseInsensitively() throws Exception {
        String email = "uniq-" + randomHex(4) + "@test.example";
        assertEquals(201, createStaff("uniq-" + randomHex(4), email, STRONG).status());
        Res dup = createStaff("uniq-" + randomHex(4), email.toUpperCase(), STRONG);
        assertEquals(409, dup.status());
        assertEquals("CONFLICT", dup.code());
        assertEquals(1, mailer.to(email).size(), "the refused account got no mail");
    }

    @Test
    void aFailedStaffMailIsReportedAndTheAccountStays() throws Exception {
        String name = "nomail-" + randomHex(4);
        mailer.fail = true;
        try {
            Res res = createStaff(name, "nomail-" + randomHex(4) + "@test.example", STRONG);
            assertEquals(201, res.status());
            assertEquals(false, res.body().get("emailSent").asBoolean());
        } finally {
            mailer.fail = false;
        }
        assertEquals(200, post("/api/staff/login", Map.of("username", name, "password", STRONG, "deviceId", UUID.randomUUID().toString()), null).status());
    }

    @Test
    void aMemberNeedsAnEmailAndGetsTheInitialPasswordByMail() throws Exception {
        assertEquals("VALIDATION_FAILED", createMember(null, STRONG).code());
        assertEquals("VALIDATION_FAILED", createMember("nope", STRONG).code());
        String email = "member-" + randomHex(4) + "@test.example";
        Res res = createMember(email, STRONG);
        assertEquals(201, res.status(), res.body().toString());
        assertNotNull(res.body().get("memberId"));
        assertEquals(true, res.body().get("emailSent").asBoolean());
        CapturingMailer.Sent mail = mailer.last(email);
        assertTrue(mail.text().contains(STRONG));
        assertTrue(mail.html().contains(STRONG));
        assertEquals(1, mailer.to(email).size());
    }

    @Test
    void aFailedMemberMailIsReportedAndTheMemberStays() throws Exception {
        String email = "member-" + randomHex(4) + "@test.example";
        mailer.fail = true;
        try {
            Res res = createMember(email, STRONG);
            assertEquals(201, res.status());
            assertEquals(false, res.body().get("emailSent").asBoolean());
        } finally {
            mailer.fail = false;
        }
        assertEquals(200, post("/api/auth/login", Map.of("email", email, "password", STRONG, "deviceId", UUID.randomUUID().toString()), null).status());
    }

    @Test
    void theMailEscapesWhatItQuotes() throws Exception {
        String email = "esc-" + randomHex(4) + "@test.example";
        Res res = post("/api/members", Map.ofEntries(Map.entry("fullName", "<script>x</script> & Co"), Map.entry("email", email),
                Map.entry("dateOfBirth", "2003-03-03"), Map.entry("cccd", String.valueOf(700_000_000_000L + Math.abs(RANDOM.nextLong() % 99_999_999_999L))),
                Map.entry("phone", "0933444555"), Map.entry("memberType", "STUDENT"), Map.entry("initialPassword", STRONG)), librarian.access());
        assertEquals(201, res.status());
        CapturingMailer.Sent mail = mailer.last(email);
        assertFalse(mail.html().contains("<script>"));
        assertTrue(mail.html().contains("&lt;script&gt;"));
        assertNull(mailer.lastRecoveryToken(email));
    }
}
