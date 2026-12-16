package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.loan.LoanService;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The right of access (export) and the right to erasure (API.md, Member section). */
class DataRightsTest extends IntegrationTest {
    @Autowired
    LoanService loanService;
    @Autowired
    shelftap.server.member.PiiCipher pii;

    UUID borrow(Session s, TitleFixture book) throws Exception {
        Res res = post("/api/loans", Map.of("tagId", book.tagIds().get(0)), s.access());
        assertEquals(201, res.status());
        return UUID.fromString(res.body().get("loanId").asString());
    }

    Res erase(Session s, String password) throws Exception {
        return post("/api/me/erasure", Map.of("password", password), s.access());
    }

    long count(String sql, Object... params) {
        var spec = jdbc.sql(sql);
        for (int i = 0; i < params.length; i++) {
            spec = spec.param("p" + i, params[i]);
        }
        return spec.query(Long.class).single();
    }

    @Test
    void theExportHoldsEverythingKeptAboutTheMember() throws Exception {
        Account me = newMember();
        Session s = login(me);
        TitleFixture out = newTitle(1);
        TitleFixture returned = newTitle(1);
        TitleFixture reserved = newTitle(1);
        borrow(s, out);
        loanService.checkIn(borrow(s, returned));
        borrow(login(newMember()), reserved); // a reservation queues for a copy that is out
        assertEquals(201, post("/api/reservations", Map.of("titleId", reserved.titleId().toString()), s.access()).status());
        assertEquals(201, post("/api/me/topups", Map.of("amountVnd", 20_000), s.access()).status());
        Session librarian = staffLogin(newStaff(shelftap.server.member.Staff.Role.LIBRARIAN));
        for (int i = 0; i < 21; i++) {
            assertEquals(200, post("/api/members/" + me.id() + "/wallet/cash-topup", Map.of("amountVnd", 10_000), librarian.access()).status());
            clock.advance(Duration.ofSeconds(1)); // the test clock stands still otherwise, and the ledger is ordered by time
        }

        Res res = get("/api/me/export", s.access());
        assertEquals(200, res.status());
        JsonNode body = res.body();
        assertEquals(me.id().toString(), body.get("member").get("memberId").asString());
        assertEquals(me.email(), body.get("member").get("email").asString());
        assertTrue(body.get("member").get("cccd").asString().matches("\\d{12}"), "the member's own CCCD is theirs to see");
        assertEquals(1, body.get("currentLoans").size());
        assertEquals(1, body.get("history").size());
        assertEquals(1, body.get("reservations").size());
        assertEquals(1, body.get("sessions").size());
        assertEquals(0, body.get("fines").size());
        JsonNode wallet = body.get("wallet");
        assertEquals(210_000, wallet.get("balanceVnd").asLong());
        assertEquals(21, wallet.get("transactions").size(), "the whole ledger, not the 20 most recent");
        assertEquals(10_000, wallet.get("transactions").get(0).get("balanceAfter").asLong(), "oldest first");
        assertEquals(1, wallet.get("topups").size());
        assertEquals("PENDING", wallet.get("topups").get(0).get("status").asString());
        assertTrue(wallet.get("topups").get(0).get("paidAt").isNull());
        assertEquals(1, count("select count(*) from audit_log where action = 'DATA_EXPORT' and actor_id = :p0", me.id().toString()));
    }

    @Test
    void anOldPasswordLoginOrACardSessionMustTypeThePasswordAgain() throws Exception {
        Account me = newMember();
        Session s = login(me);
        clock.advance(Duration.ofMinutes(20));
        Res refresh = post("/api/auth/refresh", Map.of("refreshToken", s.refresh(), "deviceId", s.device().toString()), null);
        String stale = refresh.body().get("accessToken").asString();
        assertEquals("STEP_UP_REQUIRED", get("/api/me/export", stale).code());
        assertEquals("STEP_UP_REQUIRED", post("/api/me/erasure", Map.of("password", me.password()), stale).code());
        assertEquals(200, get("/api/me/export", login(me).access()).status());
    }

    @Test
    void erasureIsRefusedWhileABookIsOutOrAFineIsUnpaidAndNothingChanges() throws Exception {
        Account me = newMember();
        Session s = login(me);
        UUID loan = borrow(s, newTitle(1));
        Res refused = erase(s, me.password());
        assertEquals(409, refused.status());
        assertEquals("ACCOUNT_HAS_OPEN_ITEMS", refused.code());
        assertEquals(200, get("/api/me", s.access()).status(), "the account is untouched");

        loanService.checkIn(loan);
        UUID fineId = UUID.randomUUID();
        jdbc.sql("insert into fine (id, loan_id, member_id, amount_vnd, assessed_at, paid_at) values (:id, null, :m, 5000, now(), null)")
                .param("id", fineId).param("m", me.id()).update();
        assertEquals("ACCOUNT_HAS_OPEN_ITEMS", erase(s, me.password()).code());
        jdbc.sql("update fine set paid_at = now() where id = :id").param("id", fineId).update();
        assertEquals(204, erase(s, me.password()).status());
    }

    @Test
    void erasureIsRefusedWhileTheWalletHasABalanceOrALedgerAndAnUnpaidTopupIsDeleted() throws Exception {
        Account me = newMember();
        Session s = login(me);
        assertEquals(201, post("/api/me/topups", Map.of("amountVnd", 50_000), s.access()).status());
        assertEquals(1, count("select count(*) from topup where member_id = :p0", me.id()));

        Session librarian = staffLogin(newStaff(shelftap.server.member.Staff.Role.LIBRARIAN));
        assertEquals(200, post("/api/members/" + me.id() + "/wallet/cash-topup", Map.of("amountVnd", 50_000), librarian.access()).status());
        Res refused = erase(s, me.password());
        assertEquals(409, refused.status());
        assertEquals("ACCOUNT_HAS_OPEN_ITEMS", refused.code());
        assertEquals(200, get("/api/me", s.access()).status(), "the account is untouched");

        // Balance spent but the ledger row stays (append-only, points at the member row): still refused, nothing changes.
        jdbc.sql("update member set balance_vnd = 0 where id = :m").param("m", me.id()).update();
        assertEquals("ACCOUNT_HAS_OPEN_ITEMS", erase(s, me.password()).code());
        assertEquals(1, count("select count(*) from member where id = :p0", me.id()));

        // No ledger at all: the unpaid top-up order goes with the account.
        Account other = newMember();
        Session os = login(other);
        assertEquals(201, post("/api/me/topups", Map.of("amountVnd", 50_000), os.access()).status());
        assertEquals(204, erase(os, other.password()).status());
        assertEquals(0, count("select count(*) from topup where member_id = :p0", other.id()));
        assertEquals(0, count("select count(*) from member where id = :p0", other.id()));
    }

    @Test
    void aWrongPasswordErasesNothingAndCountsTowardsTheLockout() throws Exception {
        Account me = newMember();
        Session s = login(me);
        Res wrong = erase(s, "not my password at all");
        assertEquals(401, wrong.status());
        assertEquals("INVALID_CREDENTIALS", wrong.code());
        assertEquals(1, count("select count(*) from member where id = :p0", me.id()));
        for (int i = 0; i < 4; i++) {
            erase(s, "still not my password " + i);
        }
        assertEquals("ACCOUNT_LOCKED", erase(s, me.password()).code(), "five wrong tries lock it, like a login");
    }

    @Test
    void erasureRemovesTheMemberAndEverythingThatPointedAtThem() throws Exception {
        Account me = newMember();
        Account waiting = newMember();
        Session s = login(me);
        Session otherPhone = login(me);
        Session waitingSession = login(waiting);
        TitleFixture returnedBook = newTitle(1);
        TitleFixture heldBook = newTitle(1);
        UUID loanId = borrow(s, returnedBook);
        loanService.checkIn(loanId);
        // someone else has the only copy of heldBook out; the erased member and another one are waiting for it
        Session holder = login(newMember());
        UUID heldLoan = borrow(holder, heldBook);
        post("/api/reservations", Map.of("titleId", heldBook.titleId().toString()), s.access());
        post("/api/reservations", Map.of("titleId", heldBook.titleId().toString()), waitingSession.access());
        loanService.checkIn(heldLoan); // the copy is now held for the erased member (first in the queue)
        assertEquals("READY", get("/api/me/reservations", s.access()).body().get(0).get("status").asString());

        assertEquals(204, erase(s, me.password()).status());

        assertEquals(0, count("select count(*) from member where id = :p0", me.id()));
        assertEquals(0, count("select count(*) from reservation where member_id = :p0", me.id()));
        assertEquals(1, count("select count(*) from loan where id = :p0 and member_id is null", loanId), "the returned loan stays, with nobody on it");
        assertEquals(0, count("select count(*) from audit_log a join loan l on l.id::text = a.target where l.id = :p0 and a.actor_id is not null", loanId));
        assertEquals(0, count("select count(*) from audit_log where actor_id = :p0 and action in ('LOAN_OUT','LOAN_RETURN','RESERVE','RESERVE_CANCEL')", me.id().toString()));
        assertEquals("READY", get("/api/me/reservations", waitingSession.access()).body().get(0).get("status").asString(), "the held copy passed to the next waiter");
        assertEquals(401, get("/api/me", s.access()).status(), "the session that erased is over");
        assertEquals(401, get("/api/me", otherPhone.access()).status(), "so are the member's other sessions");
        Res login = post("/api/auth/login", Map.of("email", me.email(), "password", me.password(), "deviceId", UUID.randomUUID().toString()), null);
        assertEquals("INVALID_CREDENTIALS", login.code(), "the account no longer exists");
        assertEquals(1, count("select count(*) from audit_log where action = 'ACCOUNT_ERASE' and outcome = 'OK' and target = :p0", me.id().toString()));
    }

    @Test
    void theEmailAndCccdCanBeRegisteredAgainAfterErasure() throws Exception {
        Account me = newMember();
        byte[] cccdIdx = pii.index(members.findById(me.id()).orElseThrow().cccd);
        assertEquals(204, erase(login(me), me.password()).status());
        assertEquals(0, count("select count(*) from member where lower(email) = lower(:p0) or cccd_idx = :p1", me.email(), cccdIdx));
    }

    @Test
    void erasureDeletesTheMembersCards() throws Exception {
        Account me = newMember();
        jdbc.sql("insert into card (card_id, member_id, status, issued_at) values ('0123456789ABCDEF', :m, 'ACTIVE', now())").param("m", me.id()).update();
        Session s = login(me);
        assertEquals(1, get("/api/me/export", s.access()).body().get("cards").size());
        assertEquals(204, erase(s, me.password()).status());
        assertEquals(0, count("select count(*) from card where member_id = :p0", me.id()));
        jdbc.sql("delete from card where card_id = '0123456789ABCDEF'").update();
    }

    @Test
    void anAdminDeletesAMemberALibrarianCannotAndOpenItemsBlockIt() throws Exception {
        Account me = newMember();
        Session s = login(me);
        String admin = staffLogin(newStaff(shelftap.server.member.Staff.Role.ADMIN)).access();
        String librarian = staffLogin(newStaff(shelftap.server.member.Staff.Role.LIBRARIAN)).access();
        UUID loanId = borrow(s, newTitle(1));

        assertEquals(403, delete("/api/members/" + me.id(), librarian).status());
        assertEquals("ACCOUNT_HAS_OPEN_ITEMS", delete("/api/members/" + me.id(), admin).code(), "a book is out");
        loanService.checkIn(loanId);
        assertEquals(204, delete("/api/members/" + me.id(), admin).status());

        assertEquals(0, count("select count(*) from member where id = :p0", me.id()));
        assertEquals(401, get("/api/me", s.access()).status(), "the member's sessions are over");
        assertEquals(404, delete("/api/members/" + me.id(), admin).status());
        assertEquals(1, count("select count(*) from audit_log where action = 'MEMBER_DELETE' and outcome = 'OK' and target = :p0", me.id().toString()));
    }
}
