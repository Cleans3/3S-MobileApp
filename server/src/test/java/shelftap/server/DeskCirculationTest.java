package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests (Testcontainers) for desk circulation, member self-returns, fine payment,
 * staff views of member loans/fines, and the amr=card PasswordChangeGateFilter exception.
 */
class DeskCirculationTest extends IntegrationTest {
    Account librarianAccount;
    Session librarian;

    @BeforeEach
    void librarianSession() throws Exception {
        librarianAccount = newStaff(Staff.Role.LIBRARIAN);
        librarian = staffLogin(librarianAccount);
    }

    long staffAuditRows(String action, String target, String outcome) {
        return jdbc.sql("select count(*) from audit_log where action = :a and target = :t and outcome = :o and actor_type = 'STAFF' and actor_id = :s")
                .param("a", action).param("t", target).param("o", outcome).param("s", librarianAccount.id().toString())
                .query(Long.class).single();
    }

    @Test
    void deskCheckoutReturnFinePaymentAndMemberLoanFineViewsWorkEndToEnd() throws Exception {
        Account member = newMember();
        TitleFixture book = newTitle(2);
        String tag1 = book.tagIds().get(0);
        String tag2 = book.tagIds().get(1);

        Res checkedOut = post("/api/desk/loans", Map.of("memberId", member.id().toString(), "tagId", tag1), librarian.access());
        assertEquals(201, checkedOut.status());
        String loanId = checkedOut.body().get("loanId").asString();
        assertEquals(1, staffAuditRows("LOAN_OUT", loanId, "OK"));

        Res loans = get("/api/members/" + member.id() + "/loans", librarian.access());
        assertEquals(200, loans.status());
        assertEquals(1, loans.body().size());
        assertEquals(loanId, loans.body().get(0).get("loanId").asString());
        assertEquals(1, staffAuditRows("MEMBER_LOANS_VIEW", member.id().toString(), "OK"));

        // Overdue by 2 days -> desk return creates a fine of 2000 VND.
        clock.advance(Duration.ofDays(16));
        librarian = staffLogin(librarianAccount);
        Res returned = post("/api/desk/returns", Map.of("tagId", tag1), librarian.access());
        assertEquals(200, returned.status());
        assertFalse(returned.body().get("loan").get("returnedAt").isNull());
        assertFalse(returned.body().get("fine").isNull());
        String fineId = returned.body().get("fine").get("fineId").asString();
        assertEquals(2000, returned.body().get("fine").get("amountVnd").asInt());
        assertEquals(1, staffAuditRows("LOAN_RETURN", loanId, "OK_FINED"));

        // Loans view only returns open loans.
        assertEquals(0, get("/api/members/" + member.id() + "/loans", librarian.access()).body().size());

        // Fines view lists the unpaid fine; desk checkout is blocked until paid.
        Res fines = get("/api/members/" + member.id() + "/fines", librarian.access());
        assertEquals(200, fines.status());
        assertEquals(1, fines.body().size());
        assertTrue(fines.body().get(0).get("paidAt").isNull());
        assertEquals("UNPAID_FINE", post("/api/desk/loans", Map.of("memberId", member.id().toString(), "tagId", tag2), librarian.access()).code());

        // Pay the fine -> 200, paying again -> 409 CONFLICT.
        Res paid = post("/api/fines/" + fineId + "/pay", null, librarian.access());
        assertEquals(200, paid.status());
        assertFalse(paid.body().get("paidAt").isNull());
        assertEquals(1, staffAuditRows("FINE_PAY", fineId, "OK"));

        Res twice = post("/api/fines/" + fineId + "/pay", null, librarian.access());
        assertEquals(409, twice.status());
        assertEquals("CONFLICT", twice.code());

        // Now checkout succeeds again.
        assertEquals(201, post("/api/desk/loans", Map.of("memberId", member.id().toString(), "tagId", tag2), librarian.access()).status());

        // Returning an unborrowed tag answers 404 NOT_FOUND.
        assertEquals(404, post("/api/desk/returns", Map.of("tagId", tag1), librarian.access()).status());
    }

    @Test
    void aRequestHoldsTheDepositUntilTheDeskHandsOverAndTakesBack() throws Exception {
        Account member = newMember();
        Session asMember = login(member);
        TitleFixture book = newTitle(2);
        jdbc.sql("update title set deposit_vnd = 50000 where id = :id").param("id", book.titleId()).update();
        String tag1 = book.tagIds().get(0);
        String tag2 = book.tagIds().get(1);

        assertEquals("INSUFFICIENT_BALANCE", post("/api/loans", Map.of("tagId", tag1), asMember.access()).code());
        assertEquals(200, post("/api/members/" + member.id() + "/wallet/cash-topup", Map.of("amountVnd", 100_000),
                librarian.access()).status());
        String first = post("/api/loans", Map.of("tagId", tag1), asMember.access()).body().get("loanId").asString();
        String second = post("/api/loans", Map.of("tagId", tag2), asMember.access()).body().get("loanId").asString();
        assertEquals(0, balance(member));
        assertTrue(get("/api/desk/tickets?state=PENDING", librarian.access()).body().size() >= 2);

        assertEquals(204, post("/api/desk/tickets/" + second + "/cancel", null, librarian.access()).status());
        assertEquals(50_000, balance(member));

        assertEquals("BORROWED", post("/api/desk/tickets/confirm", Map.of("tagId", tag1), librarian.access())
                .body().get("status").asString());
        assertEquals(0, get("/api/desk/returns/" + tag1, librarian.access()).body().get("fineVnd").asLong());
        Res returned = post("/api/desk/returns", Map.of("tagId", tag1, "damageVnd", 30_000), librarian.access());
        assertEquals(200, returned.status());
        assertEquals("RETURNED", returned.body().get("loan").get("status").asString());
        assertEquals(70_000, balance(member), "50 000 refunded, then 30 000 damage taken");

        int seen = 0;
        for (var ticket : get("/api/desk/tickets?state=CLOSED", librarian.access()).body()) {
            String id = ticket.get("loanId").asString();
            if (id.equals(first) || id.equals(second)) {
                assertTrue(ticket.get("memberName").isNull(), "closed tickets do not show who read what");
                seen++;
            }
        }
        assertEquals(2, seen);
        assertEquals(403, get("/api/desk/tickets?state=PENDING", asMember.access()).status());
    }

    @Test
    void unclaimedRequestsExpireAndLongOverdueBooksAreLost() throws Exception {
        Account member = newMember();
        TitleFixture book = newTitle(2);
        jdbc.sql("update title set deposit_vnd = 50000, price_vnd = 150000 where id = :id").param("id", book.titleId()).update();
        post("/api/members/" + member.id() + "/wallet/cash-topup", Map.of("amountVnd", 200_000), librarian.access());
        post("/api/desk/loans", Map.of("memberId", member.id().toString(), "tagId", book.tagIds().get(0)), librarian.access());
        post("/api/loans", Map.of("tagId", book.tagIds().get(1)), login(member).access());
        assertEquals(100_000, balance(member));

        clock.advance(Duration.ofMinutes(31));
        assertTrue(tickets.expirePending() >= 1);
        assertEquals(150_000, balance(member));

        clock.advance(Duration.ofDays(45));
        assertTrue(tickets.markLost() >= 1);
        assertEquals(50_000, balance(member), "the deposit is kept and the other 100 000 of the price is charged");
        assertEquals("LOST", jdbc.sql("select status from loan where copy_id = :c").param("c", book.copyIds().get(0))
                .query(String.class).single());
    }

    long balance(Account member) {
        return jdbc.sql("select balance_vnd from member where id = :id").param("id", member.id()).query(Long.class).single();
    }

    @Test
    void staffCirculationEndpointsRejectMembers() throws Exception {
        Account member = newMember();
        Session asMember = login(member);
        assertEquals(403, get("/api/members/" + member.id() + "/loans", asMember.access()).status());
        assertEquals(403, get("/api/members/" + member.id() + "/fines", asMember.access()).status());
        assertEquals(403, post("/api/desk/loans", Map.of("memberId", member.id().toString(), "tagId", "00000000000104E0"), asMember.access()).status());
        assertEquals(403, post("/api/desk/returns", Map.of("tagId", "00000000000104E0"), asMember.access()).status());
        assertEquals(403, post("/api/fines/" + UUID.randomUUID() + "/pay", null, asMember.access()).status());
    }

    @Test
    void cardSessionWithMustChangePasswordCanCirculateButStillNeedsStepUpForHistory() throws Exception {
        Account member = newMember(true, shelftap.server.member.Member.Status.ACTIVE);
        Res issued = post("/api/cards", Map.of("memberId", member.id().toString()), librarian.access());
        String cardId = issued.body().get("cardId").asString();
        byte[] adminKey = Base64.getDecoder().decode(issued.body().get("adminKey").asString());
        JCardSimCard applet = new JCardSimCard(cardId, adminKey);
        byte[][] key = applet.publicKey();
        assertEquals(204, put("/api/cards/" + cardId + "/public-key",
                Map.of("modulus", Base64.getEncoder().encodeToString(key[0]),
                        "exponent", Base64.getEncoder().encodeToString(key[1])), librarian.access()).status());

        String nonce = post("/api/cards/" + cardId + "/challenge", null, null).body().get("nonce").asString();
        byte[] sig = applet.sign(Base64.getDecoder().decode(nonce));
        Res cardAuth = post("/api/cards/" + cardId + "/auth",
                Map.of("nonce", nonce, "signature", Base64.getEncoder().encodeToString(sig), "deviceId", UUID.randomUUID().toString()), null);
        assertEquals(200, cardAuth.status());
        String token = cardAuth.body().get("accessToken").asString();

        TitleFixture book = newTitle(1);
        String tag = book.tagIds().get(0);

        assertEquals(200, get("/api/me", token).status());
        assertEquals(200, get("/api/me/loans", token).status());
        assertEquals(200, get("/api/me/fines", token).status());
        Res loan = post("/api/loans", Map.of("tagId", tag), token);
        assertEquals(201, loan.status());
        tickets.confirm(tag);
        assertEquals(200, post("/api/loans/" + loan.body().get("loanId").asString() + "/renew", null, token).status());

        assertEquals("STEP_UP_REQUIRED", get("/api/me/history", token).code());
        assertEquals("STEP_UP_REQUIRED", put("/api/me/privacy", Map.of("historyEnabled", false), token).code());
    }
}
