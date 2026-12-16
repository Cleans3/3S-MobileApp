package shelftap.server;

import org.junit.jupiter.api.Test;
import shelftap.server.member.Member;
import shelftap.server.member.Staff;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** identityVerified: a member who registered in the app cannot borrow until the desk saves the profile it checked against the ID. */
class IdentityTest extends IntegrationTest {
    Account unverifiedMember() {
        Account a = newMember();
        Member m = members.findById(a.id()).orElseThrow();
        m.identityVerified = false;
        m.dateOfBirth = null;
        m.cccd = null;
        m.phone = null;
        members.save(m);
        return a;
    }

    @Test
    void anUnverifiedMemberCannotBorrowAtTheKioskOrTheDeskButCanReserveAndReadTheWallet() throws Exception {
        Account member = unverifiedMember();
        Session session = login(member);
        Session staff = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        TitleFixture book = newTitle(1);

        Res self = post("/api/loans", Map.of("tagId", book.tagIds().get(0)), session.access());
        assertEquals(403, self.status());
        assertEquals("IDENTITY_NOT_VERIFIED", self.code());
        Res desk = post("/api/desk/loans", Map.of("memberId", member.id().toString(), "tagId", book.tagIds().get(0)), staff.access());
        assertEquals(403, desk.status());
        assertEquals("IDENTITY_NOT_VERIFIED", desk.code());
        assertEquals(0, jdbc.sql("select count(*) from loan where member_id = :m").param("m", member.id()).query(Long.class).single());

        assertEquals(200, get("/api/me/wallet", session.access()).status());
        assertEquals(200, get("/api/me", session.access()).status());
        assertEquals(201, post("/api/reservations", Map.of("titleId", newTitle(0).titleId().toString()), session.access()).status());
    }

    @Test
    void theIdentityCheckComesBeforeTheFeeCheck() throws Exception {
        Account member = unverifiedMember();
        Member m = members.findById(member.id()).orElseThrow();
        m.feePaidUntil = java.time.LocalDate.now(clock).minusDays(1);
        members.save(m);
        Res self = post("/api/loans", Map.of("tagId", newTitle(1).tagIds().get(0)), login(member).access());
        assertEquals("IDENTITY_NOT_VERIFIED", self.code());
    }

    @Test
    void staffSeeTheFlagAndNullsAndSavingTheProfileVerifies() throws Exception {
        Account member = unverifiedMember();
        Session staff = staffLogin(newStaff(Staff.Role.LIBRARIAN));

        Res list = get("/api/members?q=" + member.email(), staff.access());
        assertEquals(1, list.body().get("items").size());
        assertEquals(false, list.body().get("items").get(0).get("identityVerified").asBoolean());
        assertTrue(list.body().get("items").get(0).get("cccdMasked").isNull());

        Res detail = get("/api/members/" + member.id(), staff.access());
        assertEquals(200, detail.status());
        assertEquals(false, detail.body().get("identityVerified").asBoolean());
        assertTrue(detail.body().get("dateOfBirth").isNull());
        assertTrue(detail.body().get("cccd").isNull());
        assertTrue(detail.body().get("phone").isNull());

        String cccd = String.valueOf(400_000_000_000L + Math.abs(RANDOM.nextLong() % 99_999_999_999L));
        Res saved = put("/api/members/" + member.id(), Map.of("fullName", "Test Member", "email", member.email(), "dateOfBirth", "2001-02-03",
                "cccd", cccd, "phone", "0911222333", "memberType", "STUDENT"), staff.access());
        assertEquals(200, saved.status(), saved.body().toString());
        assertEquals(true, saved.body().get("identityVerified").asBoolean());
        assertEquals(cccd, saved.body().get("cccd").asString());
        assertTrue(get("/api/members?q=" + member.email(), staff.access()).body().get("items").get(0).get("cccdMasked").asString().endsWith(cccd.substring(8)));

        TitleFixture book = newTitle(1);
        Session session = login(member);
        assertEquals(true, get("/api/me", session.access()).body().get("identityVerified").asBoolean());
        assertEquals(201, post("/api/loans", Map.of("tagId", book.tagIds().get(0)), session.access()).status());
    }

    @Test
    void membersMadeAtTheDeskAreVerified() throws Exception {
        Account member = newMember();
        assertEquals(true, get("/api/me", login(member).access()).body().get("identityVerified").asBoolean());
        Session staff = staffLogin(newStaff(Staff.Role.LIBRARIAN));
        String email = "desk-" + randomHex(4).toLowerCase() + "@test.example";
        Res created = post("/api/members", Map.ofEntries(Map.entry("fullName", "Desk Made"), Map.entry("email", email),
                Map.entry("dateOfBirth", "2000-01-01"), Map.entry("cccd", String.valueOf(500_000_000_000L + Math.abs(RANDOM.nextLong() % 99_999_999_999L))),
                Map.entry("phone", "0900111222"), Map.entry("memberType", "PUBLIC"), Map.entry("initialPassword", "an unremarkable sentence 42")), staff.access());
        assertEquals(201, created.status());
        assertEquals(true, get("/api/members/" + created.body().get("memberId").asString(), staff.access()).body().get("identityVerified").asBoolean());
    }

    @Test
    void anUnverifiedMemberCanExportTheirData() throws Exception {
        Account member = unverifiedMember();
        assertEquals(200, get("/api/me/export", login(member).access()).status());
    }
}
