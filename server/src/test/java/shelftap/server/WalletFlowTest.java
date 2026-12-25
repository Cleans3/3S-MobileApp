package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.member.Staff;
import shelftap.server.wallet.TopupService;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests (Testcontainers) for the wallet: QR top-up lifecycle, desk cash top-up, pay-from-balance,
 * annual fee collection and the MEMBERSHIP_FEE_DUE checkout block. The dev confirm endpoint only exists under
 * profile "dev", so the payment-gateway callback is simulated by calling {@link TopupService#confirm} directly.
 */
class WalletFlowTest extends IntegrationTest {
    @Autowired
    TopupService topupService;

    Account librarianAccount;
    Session librarian;

    @BeforeEach
    void librarianSession() throws Exception {
        librarianAccount = newStaff(Staff.Role.LIBRARIAN);
        librarian = staffLogin(librarianAccount);
    }

    @Test
    void qrTopupLifecycleAndOwnershipChecks() throws Exception {
        Account member = newMember();
        Session s = login(member);

        Res me = get("/api/me", s.access());
        assertEquals(0, me.body().get("balanceVnd").asLong());
        assertEquals(100_000, me.body().get("annualFeeVnd").asLong());

        assertEquals("VALIDATION_FAILED", post("/api/me/topups", Map.of("amountVnd", 5_000), s.access()).code());
        assertEquals("VALIDATION_FAILED", post("/api/me/topups", Map.of("amountVnd", 3_000_000), s.access()).code());

        Res created = post("/api/me/topups", Map.of("amountVnd", 50_000), s.access());
        assertEquals(201, created.status());
        String topupId = created.body().get("topupId").asString();
        assertEquals("PENDING", created.body().get("status").asString());
        assertEquals("SHELFTAP-TOPUP|" + topupId + "|50000", created.body().get("qrPayload").asString());

        assertEquals(404, get("/api/me/topups/" + topupId, login(newMember()).access()).status());

        topupService.confirm(member.id(), UUID.fromString(topupId));
        topupService.confirm(member.id(), UUID.fromString(topupId));
        assertEquals("PAID", get("/api/me/topups/" + topupId, s.access()).body().get("status").asString());

        Res wallet = get("/api/me/wallet", s.access());
        assertEquals(50_000, wallet.body().get("balanceVnd").asLong());
        assertEquals(1, wallet.body().get("transactions").size());
        assertEquals("TOPUP_QR", wallet.body().get("transactions").get(0).get("kind").asString());
    }

    /** B4: outside profile dev the simulated bank callback does not exist for anyone. */
    @Test
    void theDevConfirmRouteDoesNotExistOutsideProfileDev() throws Exception {
        Session s = login(newMember());
        String topupId = post("/api/me/topups", Map.of("amountVnd", 20_000), s.access()).body().get("topupId").asString();
        Res member = post("/api/dev/topups/" + topupId + "/confirm", null, s.access());
        assertEquals(403, member.status());
        assertEquals(401, post("/api/dev/topups/" + topupId + "/confirm", null, null).status());
        assertEquals("PENDING", get("/api/me/topups/" + topupId, s.access()).body().get("status").asString());
    }

    @Test
    void expiredTopupReportsExpired() throws Exception {
        Account member = newMember();
        Session s = login(member);
        String topupId = post("/api/me/topups", Map.of("amountVnd", 20_000), s.access()).body().get("topupId").asString();
        clock.advance(Duration.ofMinutes(11));
        s = login(member);
        assertEquals("EXPIRED", get("/api/me/topups/" + topupId, s.access()).body().get("status").asString());
    }

    @Test
    void cashTopupByLibrarianIsAuditedAndMembersCannotUseStaffRoutes() throws Exception {
        Account member = newMember();
        String path = "/api/members/" + member.id() + "/wallet";

        assertEquals(403, get(path, login(member).access()).status());
        assertEquals(403, post(path + "/cash-topup", Map.of("amountVnd", 50_000), login(member).access()).status());
        assertEquals("VALIDATION_FAILED", post(path + "/cash-topup", Map.of("amountVnd", 1), librarian.access()).code());

        Res topped = post(path + "/cash-topup", Map.of("amountVnd", 50_000), librarian.access());
        assertEquals(200, topped.status());
        assertEquals(50_000, topped.body().get("balanceVnd").asLong());
        assertEquals(1, get(path, librarian.access()).body().get("transactions").size());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'WALLET_CASH_TOPUP' and target = :t")
                .param("t", member.id().toString()).query(Long.class).single());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'MEMBER_WALLET_VIEW' and target = :t")
                .param("t", member.id().toString()).query(Long.class).single());
    }

    @Test
    void payFineFromBalanceRulesAndAnnualFeeCollection() throws Exception {
        Account member = newMember();
        Session s = login(member);
        UUID fineId = UUID.randomUUID();
        jdbc.sql("insert into fine (id, member_id, amount_vnd, assessed_at) values (:id, :m, 30000, now())")
                .param("id", fineId).param("m", member.id()).update();

        String pay = "/api/me/fines/" + fineId + "/pay-from-balance";
        assertEquals("INSUFFICIENT_BALANCE", post(pay, null, s.access()).code());
        assertEquals(404, post("/api/me/fines/" + UUID.randomUUID() + "/pay-from-balance", null, s.access()).status());
        assertEquals(404, post(pay, null, login(newMember()).access()).status());

        post("/api/members/" + member.id() + "/wallet/cash-topup", Map.of("amountVnd", 50_000), librarian.access());
        Res paid = post(pay, null, s.access());
        assertEquals(200, paid.status());
        assertFalse(paid.body().get("paidAt").isNull());
        assertEquals(20_000, get("/api/me/wallet", s.access()).body().get("balanceVnd").asLong());
        assertEquals("CONFLICT", post(pay, null, s.access()).code());

        // More than a year later the PUBLIC fee (100000) is due: checkout is blocked until enough money arrives.
        // 367 days: a paid year that holds 29 February is 366 days long, and the shared clock may already be in one.
        clock.advance(Duration.ofDays(367));
        s = login(member);
        TitleFixture book = newTitle(1);
        assertEquals("MEMBERSHIP_FEE_DUE", post("/api/loans", Map.of("tagId", book.tagIds().get(0)), s.access()).code());

        librarian = staffLogin(librarianAccount);
        post("/api/members/" + member.id() + "/wallet/cash-topup", Map.of("amountVnd", 100_000), librarian.access());
        Res wallet = get("/api/me/wallet", s.access());
        assertEquals(20_000, wallet.body().get("balanceVnd").asLong());
        assertTrue(jdbc.sql("select count(*) from wallet_tx where member_id = :m and kind = 'ANNUAL_FEE'")
                .param("m", member.id()).query(Long.class).single() == 1);
        assertEquals(201, post("/api/loans", Map.of("tagId", book.tagIds().get(0)), s.access()).status());
    }

    private long balanceOf(Account member) {
        return jdbc.sql("select balance_vnd from member where id = :id").param("id", member.id()).query(Long.class).single();
    }

    private long feeTxCount(Account member) {
        return jdbc.sql("select count(*) from wallet_tx where member_id = :m and kind = 'ANNUAL_FEE'").param("m", member.id()).query(Long.class).single();
    }

    @Test
    void aPasswordLoginCollectsTheAnnualFeeWhenItIsDueAndCovered() throws Exception {
        Account member = newMember();
        jdbc.sql("update member set fee_paid_until = :d, balance_vnd = 150000 where id = :id")
                .param("d", java.time.LocalDate.now(clock).minusDays(1)).param("id", member.id()).update();

        Session s = login(member);

        assertEquals(50_000, balanceOf(member), "the PUBLIC fee of 100000 was taken at the password login");
        assertEquals(1, feeTxCount(member));
        assertEquals(201, post("/api/loans", Map.of("tagId", newTitle(1).tagIds().get(0)), s.access()).status());
        login(member);
        assertEquals(50_000, balanceOf(member), "paid for a year: the next login charges nothing");
        assertEquals(1, feeTxCount(member));
    }

    @Test
    void aPasswordLoginWithTooLittleBalanceStillSucceedsAndTheFeeStaysDue() throws Exception {
        Account member = newMember();
        jdbc.sql("update member set fee_paid_until = :d, balance_vnd = 20000 where id = :id")
                .param("d", java.time.LocalDate.now(clock).minusDays(1)).param("id", member.id()).update();

        Session s = login(member); // login() asserts 200

        assertEquals(20_000, balanceOf(member));
        assertEquals(0, feeTxCount(member));
        assertEquals("MEMBERSHIP_FEE_DUE", post("/api/loans", Map.of("tagId", newTitle(1).tagIds().get(0)), s.access()).code());
    }
}
