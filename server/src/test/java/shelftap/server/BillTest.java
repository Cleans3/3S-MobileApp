package shelftap.server;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static shelftap.server.member.Staff.Role.LIBRARIAN;

/** server/API.md: what a member owes, paying exactly that, cash back, and one history of it all. Profile test has no dev confirm route. */
class BillTest extends IntegrationTest {
    @org.springframework.beans.factory.annotation.Autowired
    shelftap.server.wallet.TopupService topups;

    /** Returned overdue books, one fine of {@code days} * 1000 each. All lent first: an unpaid fine blocks the next loan. */
    private void fine(Session desk, Account account, int... days) throws Exception {
        TitleFixture book = newTitle(days.length);
        for (String tag : book.tagIds()) {
            assertEquals(201, post("/api/desk/loans", Map.of("memberId", account.id(), "tagId", tag), desk.access()).status());
        }
        for (int i = 0; i < days.length; i++) {
            jdbc.sql("update loan set due_at = :due where copy_id = :copy")
                    .param("due", java.time.OffsetDateTime.ofInstant(clock.instant().minus(Duration.ofDays(days[i])).plusSeconds(60),
                            java.time.ZoneOffset.UTC))
                    .param("copy", book.copyIds().get(i)).update();
            assertEquals(200, post("/api/desk/returns", Map.of("tagId", book.tagIds().get(i)), desk.access()).status());
            clock.advance(Duration.ofSeconds(1)); // fines are paid oldest first
        }
    }

    private void oweFee(Account account) {
        jdbc.sql("update member set fee_paid_until = :d, discount_student = true where id = :id")
                .param("d", LocalDate.now(clock).minusDays(1)).param("id", account.id()).update();
    }

    private List<String> history(Session desk, Account account) throws Exception {
        List<String> rows = new ArrayList<>();
        get("/api/members/" + account.id() + "/payments?size=50", desk.access()).body().get("items").forEach(p -> rows.add(
                String.join(" ", p.get("kind").asString(), p.get("method").asString(), p.get("effect").asString(), p.get("amountVnd").asString())));
        rows.sort(String::compareTo);
        return rows;
    }

    @Test
    void settlingPaysExactlyWhatIsOwedAndConfirmingTwiceCreditsOnce() throws Exception {
        Session desk = staffLogin(newStaff(LIBRARIAN));
        Account account = newMember();
        Session member = login(account);
        Res nothing = post("/api/me/topups", Map.of("settle", true), member.access());
        assertEquals("CONFLICT", nothing.code());
        assertEquals("VALIDATION_FAILED", post("/api/me/topups", Map.of(), member.access()).code());
        assertEquals("VALIDATION_FAILED", post("/api/me/topups", Map.of("settle", true, "amountVnd", 20000), member.access()).code());

        fine(desk, account, 3);
        oweFee(account);
        JsonNode bills = get("/api/me/bills", member.access()).body();
        assertEquals(53_000, bills.get("totalVnd").asLong());
        assertEquals(53_000, bills.get("shortfallVnd").asLong());
        assertEquals("ANNUAL_FEE", bills.get("items").get(0).get("kind").asString());
        assertEquals(100_000, bills.get("items").get(0).get("listPriceVnd").asLong());
        assertEquals(50, bills.get("items").get(0).get("discountPercent").asInt());
        assertEquals(3000, bills.get("items").get(1).get("amountVnd").asLong());
        assertTrue(bills.get("items").get(1).get("listPriceVnd").isNull());
        assertEquals("INSUFFICIENT_BALANCE", post("/api/me/bills/pay", null, member.access()).code());

        Res order = post("/api/me/topups", Map.of("settle", true), member.access());
        assertEquals(201, order.status(), () -> order.body().toString());
        assertEquals(53_000, order.body().get("amountVnd").asLong());
        assertTrue(order.body().get("settle").asBoolean());
        UUID topupId = UUID.fromString(order.body().get("topupId").asString());
        topups.confirm(account.id(), topupId);
        topups.confirm(account.id(), topupId);

        JsonNode after = get("/api/members/" + account.id() + "/bills", desk.access()).body();
        assertEquals(0, after.get("items").size());
        assertEquals(0, after.get("balanceVnd").asLong());
        assertEquals(List.of("ANNUAL_FEE BALANCE DEBIT 50000", "FINE BALANCE DEBIT 3000", "TOPUP QR CREDIT 53000"), history(desk, account));
    }

    private static List<String> kinds(JsonNode rows) {
        List<String> kinds = new ArrayList<>();
        rows.forEach(r -> kinds.add(r.get("kind").asString()));
        return kinds;
    }

    /** The test clock stands still here, as one second does for a real payment: every row below has the same time. */
    @Test
    void rowsOfTheSameSecondReadInTheOrderTheMoneyMoved() throws Exception {
        Session desk = staffLogin(newStaff(LIBRARIAN));
        Account account = newMember();
        fine(desk, account, 3);
        oweFee(account);
        Res order = post("/api/me/topups", Map.of("settle", true), login(account).access());
        topups.confirm(account.id(), UUID.fromString(order.body().get("topupId").asString()));
        String wallet = "/api/members/" + account.id() + "/wallet";
        assertEquals(200, post(wallet + "/cash-topup", Map.of("amountVnd", 20000), desk.access()).status());
        assertEquals(200, post(wallet + "/refund", Map.of("amountVnd", 20000), desk.access()).status());

        assertEquals(List.of("REFUND", "FINE", "ANNUAL_FEE", "TOPUP", "TOPUP"),
                kinds(get("/api/members/" + account.id() + "/payments", desk.access()).body().get("items")));
        List<String> newestFirst = kinds(get(wallet, desk.access()).body().get("transactions"));
        assertEquals(List.of("REFUND_CASH", "FINE_PAYMENT", "ANNUAL_FEE"), newestFirst.subList(0, 3), newestFirst::toString);
        List<String> oldestFirst = kinds(get("/api/me/export", login(account).access()).body().get("wallet").get("transactions"));
        assertEquals(newestFirst.reversed(), oldestFirst);
    }

    @Test
    void payingFromTheBalanceIsAllOrNothingAndTheRestCanBeTakenBackInCash() throws Exception {
        Account librarian = newStaff(LIBRARIAN);
        Session desk = staffLogin(librarian);
        Account account = newMember();
        Session member = login(account);
        fine(desk, account, 2, 5);
        String cashFine = get("/api/members/" + account.id() + "/bills", desk.access()).body().get("items").get(0).get("refId").asString();
        assertEquals(200, post("/api/fines/" + cashFine + "/pay", null, desk.access()).status());

        assertEquals(200, post("/api/members/" + account.id() + "/wallet/cash-topup", Map.of("amountVnd", 20000), desk.access()).status());
        Res paid = post("/api/me/bills/pay", null, member.access());
        assertEquals(200, paid.status(), () -> paid.body().toString());
        assertEquals(0, paid.body().get("items").size());
        assertEquals(15_000, paid.body().get("balanceVnd").asLong());

        String refund = "/api/members/" + account.id() + "/wallet/refund";
        assertEquals("VALIDATION_FAILED", post(refund, Map.of("amountVnd", 0), desk.access()).code());
        assertEquals("INSUFFICIENT_BALANCE", post(refund, Map.of("amountVnd", 15_001), desk.access()).code());
        assertEquals("FORBIDDEN", post(refund, Map.of("amountVnd", 1), member.access()).code());
        clock.advance(Duration.ofSeconds(1)); // the ledger lists newest first
        Res back = post(refund, Map.of("amountVnd", 15_000), desk.access());
        assertEquals(200, back.status(), () -> back.body().toString());
        assertEquals(0, back.body().get("balanceVnd").asLong());
        assertEquals("REFUND_CASH", back.body().get("transactions").get(0).get("kind").asString());
        assertEquals(List.of("FINE BALANCE DEBIT 5000", "FINE CASH NONE 2000", "REFUND CASH DEBIT 15000", "TOPUP CASH CREDIT 20000"),
                history(desk, account));

        clock.advance(Duration.ofMinutes(6));
        assertEquals("STEP_UP_REQUIRED", post(refund, Map.of("amountVnd", 1), desk.access()).code());
    }
}
