package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.member.Member;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fines list, reports, policy and the member profile edit. */
class ReportsTest extends IntegrationTest {
    String staff;

    @BeforeEach
    void staffSession() throws Exception {
        staff = staffLogin(newStaff(Staff.Role.LIBRARIAN)).access();
    }

    static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    UUID loan(UUID copyId, UUID memberId, Instant out, Instant due, Instant returned) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into loan (id, copy_id, member_id, out_at, due_at, returned_at, renewals) values (:id, :c, :m, :o, :d, :r, 0)")
                .param("id", id).param("c", copyId).param("m", memberId).param("o", utc(out)).param("d", utc(due))
                .param("r", returned == null ? null : utc(returned), java.sql.Types.TIMESTAMP_WITH_TIMEZONE).update();
        return id;
    }

    UUID fine(UUID loanId, UUID memberId, int amount, Instant assessed, Instant paid) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into fine (id, loan_id, member_id, amount_vnd, assessed_at, paid_at) values (:id, :l, :m, :a, :s, :p)")
                .param("id", id).param("l", loanId).param("m", memberId).param("a", amount).param("s", utc(assessed))
                .param("p", paid == null ? null : utc(paid), java.sql.Types.TIMESTAMP_WITH_TIMEZONE).update();
        return id;
    }

    static JsonNode find(JsonNode array, String field, String value) {
        for (JsonNode n : array) {
            if (value.equals(n.get(field).asString())) {
                return n;
            }
        }
        return null;
    }

    @Test
    void finesListIsFilteredAndOrdered() throws Exception {
        Account member = newMember();
        TitleFixture book = newTitle("Fined Book " + randomHex(3), 2);
        Instant future = clock.instant().plus(Duration.ofDays(3650));
        UUID unpaidLoan = loan(book.copyIds().get(0), member.id(), future.minus(Duration.ofDays(20)), future.minus(Duration.ofDays(6)), future);
        UUID paidLoan = loan(book.copyIds().get(1), member.id(), future.minus(Duration.ofDays(30)), future.minus(Duration.ofDays(16)), future);
        UUID unpaid = fine(unpaidLoan, member.id(), 5000, future.plus(Duration.ofDays(2)), null);
        UUID paid = fine(paidLoan, member.id(), 2000, future.plus(Duration.ofDays(3)), future.plus(Duration.ofDays(4)));

        Res def = get("/api/fines", staff);
        assertEquals(200, def.status());
        assertEquals(0, def.body().get("page").asInt());
        assertEquals(20, def.body().get("size").asInt());
        JsonNode first = def.body().get("items").get(0);
        assertEquals(unpaid.toString(), first.get("fineId").asString());
        assertEquals(unpaidLoan.toString(), first.get("loanId").asString());
        assertEquals(member.id().toString(), first.get("memberId").asString());
        assertEquals("Test Member", first.get("fullName").asString());
        assertEquals(book.title(), first.get("title").asString());
        assertEquals(5000, first.get("amountVnd").asInt());
        assertTrue(first.get("paidAt").isNull());
        assertNull(find(def.body().get("items"), "fineId", paid.toString()));

        Res paidOnly = get("/api/fines?status=PAID", staff);
        assertEquals(paid.toString(), paidOnly.body().get("items").get(0).get("fineId").asString());
        assertFalse(paidOnly.body().get("items").get(0).get("paidAt").isNull());

        Res all = get("/api/fines?status=ALL&size=1000", staff);
        assertEquals(50, all.body().get("size").asInt());
        long total = all.body().get("total").asLong();
        assertTrue(total >= 2);
        assertEquals(unpaid.toString(), all.body().get("items").get(0).get("fineId").asString());
        // unpaid before paid
        boolean seenPaid = false;
        for (JsonNode f : all.body().get("items")) {
            boolean isPaid = !f.get("paidAt").isNull();
            assertTrue(!seenPaid || isPaid, "unpaid rows come first");
            seenPaid |= isPaid;
        }
        assertEquals(1, get("/api/fines?status=PAID&page=0&size=1", staff).body().get("items").size());

        assertEquals("VALIDATION_FAILED", get("/api/fines?status=BOGUS", staff).code());
        assertEquals(400, get("/api/fines?page=-1", staff).status());
        assertEquals(400, get("/api/fines?size=0", staff).status());
        assertEquals(403, get("/api/fines", login(newMember()).access()).status());
        assertEquals(401, get("/api/fines", null).status());
        assertTrue(jdbc.sql("select count(*) from audit_log where action = 'FINES_VIEW'").query(Long.class).single() >= 1);
    }

    @Test
    void overdueListsOpenLoansPastDue() throws Exception {
        Account member = newMember();
        TitleFixture book = newTitle("Overdue " + randomHex(3), 3);
        Instant now = clock.instant();
        UUID late = loan(book.copyIds().get(0), member.id(), now.minus(Duration.ofDays(20)), now.minus(Duration.ofHours(36)), null);
        UUID returnedLate = loan(book.copyIds().get(1), member.id(), now.minus(Duration.ofDays(20)), now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(1)));
        UUID notDue = loan(book.copyIds().get(2), member.id(), now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(13)), null);

        Res res = get("/api/reports/overdue", staff);
        assertEquals(200, res.status());
        JsonNode row = find(res.body(), "loanId", late.toString());
        assertNotNull(row);
        assertEquals(member.id().toString(), row.get("memberId").asString());
        assertEquals("Test Member", row.get("fullName").asString());
        assertEquals(book.title(), row.get("title").asString());
        assertEquals(2, row.get("daysOverdue").asInt());
        assertNotNull(row.get("barcode").asString());
        assertNull(find(res.body(), "loanId", returnedLate.toString()));
        assertNull(find(res.body(), "loanId", notDue.toString()));
        String previous = "";
        for (JsonNode n : res.body()) {
            String due = n.get("dueAt").asString();
            assertTrue(previous.compareTo(due) <= 0, "dueAt ascending");
            previous = due;
        }
        assertEquals(403, get("/api/reports/overdue", login(newMember()).access()).status());
        assertEquals(401, get("/api/reports/overdue", null).status());
    }

    @Test
    void popularAndActiveMembersCountLoansInTheWindow() throws Exception {
        Account busy = newMember();
        Account quiet = newMember();
        TitleFixture hot = newTitle("Hot " + randomHex(3), 3);
        TitleFixture cold = newTitle("Cold " + randomHex(3), 1);
        TitleFixture old = newTitle("Old " + randomHex(3), 1);
        Instant now = clock.instant();
        // returned loans, so one copy can carry several of them
        for (int i = 0; i < 5; i++) {
            Instant out = now.minus(Duration.ofDays(2 + i));
            loan(hot.copyIds().get(i % 3), i < 4 ? busy.id() : quiet.id(), out, out.plus(Duration.ofDays(14)), out.plus(Duration.ofDays(1)));
        }
        loan(cold.copyIds().get(0), quiet.id(), now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(13)), null);
        Instant ancient = now.minus(Duration.ofDays(100));
        loan(old.copyIds().get(0), quiet.id(), ancient, ancient.plus(Duration.ofDays(14)), ancient.plus(Duration.ofDays(2)));

        Res popular = get("/api/reports/popular?days=30&limit=100", staff);
        assertEquals(200, popular.status());
        JsonNode hotRow = find(popular.body(), "titleId", hot.titleId().toString());
        assertEquals(5, hotRow.get("loans").asLong());
        assertEquals(hot.title(), hotRow.get("title").asString());
        assertEquals(1, find(popular.body(), "titleId", cold.titleId().toString()).get("loans").asLong());
        assertNull(find(popular.body(), "titleId", old.titleId().toString()));
        long last = Long.MAX_VALUE;
        for (JsonNode n : popular.body()) {
            assertTrue(n.get("loans").asLong() <= last, "most loans first");
            last = n.get("loans").asLong();
        }
        assertNotNull(find(get("/api/reports/popular?days=365&limit=100", staff).body(), "titleId", old.titleId().toString()));
        assertEquals(1, get("/api/reports/popular?limit=1", staff).body().size());

        Res active = get("/api/reports/active-members?days=30&limit=100", staff);
        assertEquals(200, active.status());
        JsonNode busyRow = find(active.body(), "memberId", busy.id().toString());
        assertEquals(4, busyRow.get("loans").asLong());
        assertEquals("Test Member", busyRow.get("fullName").asString());
        assertEquals(2, find(active.body(), "memberId", quiet.id().toString()).get("loans").asLong());
        assertEquals(1, get("/api/reports/active-members?limit=1", staff).body().size());

        for (String bad : new String[]{"days=0", "days=366", "limit=0", "limit=101", "days=x"}) {
            assertEquals(400, get("/api/reports/popular?" + bad, staff).status(), bad);
            assertEquals(400, get("/api/reports/active-members?" + bad, staff).status(), bad);
        }
        assertEquals(403, get("/api/reports/popular", login(newMember()).access()).status());
        assertEquals(401, get("/api/reports/active-members", null).status());
    }

    @Test
    void policyShowsTheConfiguredRules() throws Exception {
        Res res = get("/api/policy", staff);
        assertEquals(200, res.status());
        assertEquals(14, res.body().get("loanDays").asInt());
        assertEquals(5, res.body().get("maxLoans").asInt());
        assertEquals(1, res.body().get("maxRenewals").asInt());
        assertEquals(1000, res.body().get("finePerDayVnd").asInt());
        assertEquals(50_000, res.body().get("annualFeeVnd").get("STUDENT").asLong());
        assertEquals(0, res.body().get("annualFeeVnd").get("STAFF").asLong());
        assertEquals(100_000, res.body().get("annualFeeVnd").get("PUBLIC").asLong());
        assertEquals(403, get("/api/policy", login(newMember()).access()).status());
        assertEquals(401, get("/api/policy", null).status());
    }

    // --- PUT /api/members/{id} ---

    Map<String, Object> profile(String name, String email, String cccd) {
        Map<String, Object> body = new HashMap<>();
        body.put("fullName", name);
        body.put("email", email);
        body.put("dateOfBirth", "1999-09-09");
        body.put("cccd", cccd);
        body.put("phone", "+84912345678");
        body.put("memberType", "STUDENT");
        return body;
    }

    @Test
    void memberEditUpdatesTheProfile() throws Exception {
        Account member = newMember();
        String email = "edited-" + randomHex(4).toLowerCase() + "@test.example";
        String cccd = StaffMemberTest.uniqueCccd();
        Res res = put("/api/members/" + member.id(), profile("  Renamed Person ", email, cccd), staff);
        assertEquals(200, res.status());
        assertEquals("Renamed Person", res.body().get("fullName").asString());
        assertEquals(email, res.body().get("email").asString());
        assertEquals(cccd, res.body().get("cccd").asString());
        assertEquals("1999-09-09", res.body().get("dateOfBirth").asString());
        assertEquals("STUDENT", res.body().get("memberType").asString());
        assertEquals("ACTIVE", res.body().get("status").asString());
        Member stored = members.findById(member.id()).orElseThrow();
        assertEquals("Renamed Person", stored.fullName);
        assertEquals(Member.Type.STUDENT, stored.memberType());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'MEMBER_EDIT' and target = :t")
                .param("t", member.id().toString()).query(Long.class).single());
        // saving the same values again (own email and CCCD) is not a conflict
        assertEquals(200, put("/api/members/" + member.id(), profile("Renamed Person", email, cccd), staff).status());
    }

    @Test
    void memberEditRefusesAnotherMembersEmailOrCccd() throws Exception {
        Account a = newMember();
        Account b = newMember();
        Member other = members.findById(b.id()).orElseThrow();
        Res email = put("/api/members/" + a.id(), profile("Name", other.email.toUpperCase(), StaffMemberTest.uniqueCccd()), staff);
        assertEquals(409, email.status());
        assertEquals("CONFLICT", email.code());
        Res cccd = put("/api/members/" + a.id(), profile("Name", "free-" + randomHex(4).toLowerCase() + "@test.example", other.cccd), staff);
        assertEquals(409, cccd.status());
    }

    @Test
    void memberEditValidatesAndChecksTheRole() throws Exception {
        Account member = newMember();
        String email = "v-" + randomHex(4).toLowerCase() + "@test.example";
        assertEquals(400, put("/api/members/" + member.id(), profile("Name", "not-an-email", StaffMemberTest.uniqueCccd()), staff).status());
        assertEquals("VALIDATION_FAILED", put("/api/members/" + member.id(), profile("Name", email, "123"), staff).code());
        Map<String, Object> noName = profile("", email, StaffMemberTest.uniqueCccd());
        assertEquals(400, put("/api/members/" + member.id(), noName, staff).status());
        Map<String, Object> future = profile("Name", email, StaffMemberTest.uniqueCccd());
        future.put("dateOfBirth", "2999-01-01");
        assertEquals(400, put("/api/members/" + member.id(), future, staff).status());
        assertEquals(404, put("/api/members/" + UUID.randomUUID(), profile("Name", email, StaffMemberTest.uniqueCccd()), staff).status());
        String memberToken = login(member).access();
        assertEquals(403, put("/api/members/" + member.id(), profile("Name", email, StaffMemberTest.uniqueCccd()), memberToken).status());
        assertEquals(401, put("/api/members/" + member.id(), profile("Name", email, StaffMemberTest.uniqueCccd()), null).status());
    }
}
