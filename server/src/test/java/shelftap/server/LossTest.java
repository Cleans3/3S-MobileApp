package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.loan.Retention;
import shelftap.server.security.JwtService;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static shelftap.server.member.Staff.Role.LIBRARIAN;

/** server/API.md "Lost and damaged books" and "Closed reservations". */
class LossTest extends IntegrationTest {
    @Autowired
    Retention retention;
    @Autowired
    JwtService jwt;

    /** A member with one book out. */
    private record Out(Account account, Session member, TitleFixture book, String loanId, String ticketId) {
        UUID copyId() {
            return book.copyIds().get(0);
        }
    }

    private Session staff() throws Exception {
        return staffLogin(newStaff(LIBRARIAN));
    }

    private Out borrow() throws Exception {
        Account account = newMember();
        Session member = login(account);
        TitleFixture book = newTitle(1);
        Res loan = post("/api/loans", Map.of("tagId", book.tagIds().get(0)), member.access());
        assertEquals(201, loan.status(), () -> loan.body().toString());
        String loanId = loan.body().get("loanId").asString();
        String ticketId = jdbc.sql("select id::text from ticket where loan_id = cast(:l as uuid)").param("l", loanId).query(String.class).single();
        return new Out(account, member, book, loanId, ticketId);
    }

    /** Past the access token's life: the clock moved, so both sides sign in again. */
    private Out later(Out out, Duration by) throws Exception {
        clock.advance(by);
        return new Out(out.account(), login(out.account()), out.book(), out.loanId(), out.ticketId());
    }

    private Res report(Out out, String kind) throws Exception {
        return post("/api/me/loans/" + out.loanId() + "/report", Map.of("kind", kind), out.member().access());
    }

    private Res resolve(Session desk, String ticketId, String outcome, Integer chargeVnd) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("outcome", outcome));
        if (chargeVnd != null) {
            body.put("chargeVnd", chargeVnd);
        }
        return post("/api/desk/tickets/" + ticketId + "/resolve", body, desk.access());
    }

    private JsonNode ok(Res res) {
        assertEquals(200, res.status(), () -> res.body().toString());
        return res.body();
    }

    private Res found(Session desk, UUID copyId) throws Exception {
        return post("/api/desk/copies/" + copyId + "/found", null, desk.access());
    }

    private long count(String sql, Object param) {
        return jdbc.sql(sql).param("p", param).query(Long.class).single();
    }

    private long balance(Account account) {
        return count("select balance_vnd from member where id = :p", account.id());
    }

    private static List<String> texts(JsonNode items, String field) {
        List<String> out = new ArrayList<>();
        items.forEach(i -> out.add(i.path(field).asString()));
        return out;
    }

    private static List<Res> race(Callable<Res> a, Callable<Res> b) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Res>> futures = new ArrayList<>();
            for (Callable<Res> call : List.of(a, b)) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return call.call();
                }));
            }
            go.countDown();
            return List.of(futures.get(0).get(), futures.get(1).get());
        } finally {
            pool.shutdownNow();
        }
    }

    private String historyOff(Out out) throws Exception {
        assertEquals(200, put("/api/me/privacy", Map.of("historyEnabled", false), out.member().access()).status());
        return out.loanId();
    }

    @Test
    void aReportWaitsForTheDeskAndOnlyItsOwnerCanMakeOrWithdrawIt() throws Exception {
        Session desk = staff();
        Out out = borrow();
        Session other = login(newMember());
        String path = "/api/me/loans/" + out.loanId() + "/report";

        Res foreign = post(path, Map.of("kind", "LOST"), other.access());
        assertEquals(404, foreign.status());
        assertEquals("NOT_FOUND", foreign.code());
        assertEquals(404, delete(path, other.access()).status());
        assertEquals(404, delete(path, out.member().access()).status(), "nothing reported yet");
        assertEquals(400, post(path, Map.of("kind", "EATEN"), out.member().access()).status());

        Res reported = report(out, "DAMAGED");
        assertEquals(201, reported.status(), () -> reported.body().toString());
        assertEquals("DAMAGED", reported.body().get("report").get("kind").asString());
        assertEquals("MEMBER", reported.body().get("report").get("source").asString());
        assertFalse(reported.body().get("renewable").asBoolean());
        assertEquals(150_000, reported.body().get("replacementVnd").asLong());
        assertEquals("CONFLICT", report(out, "LOST").code());
        assertEquals("RENEWAL_NOT_ALLOWED", post("/api/loans/" + out.loanId() + "/renew", null, out.member().access()).code());

        JsonNode listed = ok(get("/api/desk/tickets?status=REPORTED&memberId=" + out.account().id(), desk.access())).get("items");
        JsonNode mine = null;
        for (JsonNode t : listed) {
            if (t.get("ticketId").asString().equals(out.ticketId())) {
                mine = t;
            }
        }
        assertEquals("DAMAGED", mine.get("report").get("kind").asString());
        assertEquals(150_000, mine.get("charges").get("lostVnd").asLong());
        assertEquals(150_000, mine.get("charges").get("majorVnd").asLong());
        assertEquals(45_000, mine.get("charges").get("minorVnd").asLong());

        assertEquals(204, delete(path, out.member().access()).status());
        assertTrue(ok(get("/api/desk/tickets/" + out.ticketId(), desk.access())).get("report").isNull());
        assertEquals(1, count("select count(*) from audit_log where action = 'LOAN_REPORT_WITHDRAW' and outcome = 'OK' and target = :p", out.loanId()));

        // Any normal return closes an open report by itself.
        assertEquals(201, report(out, "LOST").status());
        assertEquals(200, post("/api/desk/tickets/" + out.ticketId() + "/return", null, desk.access()).status());
        assertEquals(0, count("select count(*) from loan_report where status = 'OPEN' and loan_id = cast(:p as uuid)", out.loanId()));
        assertEquals("CONFLICT", resolve(desk, out.ticketId(), "LOST", null).code(), "a returned ticket is not borrowed");
    }

    @Test
    void aCardSessionMayReportLikeItMayRenewEvenOnAOneTimePassword() throws Exception {
        Out out = borrow();
        jdbc.sql("update member set must_change_password = true where id = :id").param("id", out.account().id()).update();
        String sid = claims(out.member().access()).get("sid").asString();
        String tap = jwt.issue(out.account().id(), "MEMBER", List.of("card"), UUID.fromString(sid), out.member().device(), clock.instant());
        String path = "/api/me/loans/" + out.loanId() + "/report";
        assertEquals(201, post(path, Map.of("kind", "LOST"), tap).status());
        assertEquals(204, delete(path, tap).status());
    }

    @Test
    void twoDesksAtOnceChargeOnceAndTheMemberIsMailedWithoutTheTitle() throws Exception {
        Session first = staff();
        Session second = staff();
        Out out = borrow();

        List<Res> both = race(() -> resolve(first, out.ticketId(), "LOST", null), () -> resolve(second, out.ticketId(), "LOST", null));

        assertEquals(List.of(200, 409), both.stream().map(Res::status).sorted().toList(), () -> both.toString());
        assertEquals("CONFLICT", resolve(first, out.ticketId(), "LOST", null).code(), "nor a third time");
        assertEquals(1, count("select count(*) from fine where member_id = :p", out.account().id()));
        JsonNode result = both.stream().filter(r -> r.status() == 200).findFirst().orElseThrow().body();
        assertEquals("LOST", result.get("charge").get("kind").asString());
        assertEquals(150_000, result.get("charge").get("amountVnd").asInt());
        assertTrue(result.get("overdueFine").isNull());
        assertFalse(result.get("held").asBoolean());
        assertEquals("LOST", result.get("ticket").get("status").asString());
        assertTrue(result.get("ticket").get("memberId").isNull(), "a closed ticket names nobody");
        assertTrue(result.get("ticket").get("charges").isNull());
        assertEquals("LOST", jdbc.sql("select status from copy where id = :id").param("id", out.copyId()).query(String.class).single());
        assertEquals("UNPAID_FINE", post("/api/loans", Map.of("tagId", newTitle(1).tagIds().get(0)), out.member().access()).code());

        CapturingMailer.Sent mail = mailer.last(out.account().email());
        assertTrue(mail.text().contains("150000"), mail.text());
        assertFalse(mail.text().contains(out.book().title()) || mail.subject().contains(out.book().title()) || mail.html().contains(out.book().title()));
        assertEquals(1, mailer.to(out.account().email()).size());
        assertEquals("LOST", jdbc.sql("select outcome from audit_log where action = 'TICKET_RESOLVE' and target = :t")
                .param("t", out.ticketId()).query(String.class).single());
    }

    @Test
    void aMailThatFailsDoesNotUndoTheDecision() throws Exception {
        Session desk = staff();
        Out out = borrow();
        mailer.fail = true;
        try {
            assertEquals("DAMAGED", ok(resolve(desk, out.ticketId(), "DAMAGED_MAJOR", 20_000)).get("charge").get("kind").asString());
        } finally {
            mailer.fail = false;
        }
        assertEquals("WITHDRAWN", jdbc.sql("select status from copy where id = :id").param("id", out.copyId()).query(String.class).single());
    }

    @Test
    void minorDamageReturnsTheBookToTheNextReservationAndDismissLeavesTheLoanOn() throws Exception {
        Session desk = staff();
        Out out = borrow();
        Account waiter = newMember();
        assertEquals(201, post("/api/reservations", Map.of("titleId", out.book().titleId()), login(waiter).access()).status());
        assertEquals(201, report(out, "DAMAGED").status());

        JsonNode dismissed = ok(resolve(desk, out.ticketId(), "DISMISS", 999_999_999));
        assertEquals("BORROWED", dismissed.get("ticket").get("status").asString());
        assertTrue(dismissed.get("ticket").get("report").isNull());
        assertTrue(dismissed.get("charge").isNull());
        assertEquals(400, resolve(desk, out.ticketId(), "DAMAGED_MINOR", 10_000_001).status());
        assertEquals(400, resolve(desk, out.ticketId(), "DAMAGED_MINOR", -1).status());
        assertEquals(404, resolve(desk, UUID.randomUUID().toString(), "DAMAGED_MINOR", null).status());
        assertEquals(403, resolve(out.member(), out.ticketId(), "DISMISS", null).status());

        JsonNode minor = ok(resolve(desk, out.ticketId(), "DAMAGED_MINOR", null)); // no report needed
        assertEquals(45_000, minor.get("charge").get("amountVnd").asInt());
        assertEquals("RETURNED", minor.get("ticket").get("status").asString());
        assertTrue(minor.get("held").asBoolean());
        assertEquals(waiter.id().toString(), minor.get("heldFor").get("memberId").asString());
        assertEquals("LENDABLE", jdbc.sql("select status from copy where id = :id").param("id", out.copyId()).query(String.class).single());

        Out free = borrow();
        assertTrue(ok(resolve(desk, free.ticketId(), "DAMAGED_MINOR", 0)).get("charge").isNull(), "0 = no charge");
        assertEquals(0, count("select count(*) from fine where member_id = :p", free.account().id()));
    }

    @Test
    void aLoanWithAnOverdueFineAndAChargeShowsBothEverywhere() throws Exception {
        Session desk = staff();
        Out out = borrow();
        out = later(out, Duration.ofDays(17)); // 3 days late
        desk = staff();
        assertEquals(201, report(out, "LOST").status());
        out = later(out, Duration.ofDays(5)); // days after the member's report do not count
        desk = staff();

        JsonNode result = ok(resolve(desk, out.ticketId(), "LOST", 60_000));
        assertEquals(3000, result.get("overdueFine").get("amountVnd").asInt());
        assertEquals("OVERDUE", result.get("overdueFine").get("kind").asString());
        assertEquals(60_000, result.get("charge").get("amountVnd").asInt());

        List<String> both = List.of("LOST", "OVERDUE");
        String memberId = out.account().id().toString();
        assertEquals(both, texts(ok(get("/api/me/fines", out.member().access())), "kind").stream().sorted().toList());
        assertEquals(both, texts(ok(get("/api/members/" + memberId + "/fines", desk.access())), "kind").stream().sorted().toList());
        List<String> rows = new ArrayList<>();
        ok(get("/api/fines?size=50", desk.access())).get("items").forEach(f -> {
            if (memberId.equals(f.get("memberId").asString())) {
                rows.add(f.get("kind").asString());
            }
        });
        assertEquals(both, rows.stream().sorted().toList());
        JsonNode bills = ok(get("/api/me/bills", out.member().access()));
        assertEquals(both, texts(bills.get("items"), "fineKind").stream().sorted().toList());
        assertEquals(List.of("FINE", "FINE"), texts(bills.get("items"), "kind"));
        assertEquals(63_000, bills.get("totalVnd").asLong());
        assertEquals(2, ok(get("/api/me/export", out.member().access())).get("fines").size());

        jdbc.sql("update member set balance_vnd = 63000 where id = :id").param("id", out.account().id()).update();
        assertEquals(200, post("/api/me/bills/pay", null, out.member().access()).status());
        JsonNode payments = ok(get("/api/members/" + memberId + "/payments", desk.access())).get("items");
        assertEquals(both, texts(payments, "fineKind").stream().sorted().toList());
    }

    @Test
    void aCopyFoundTwiceIsRefundedOnce() throws Exception {
        Session desk = staff();
        Out out = borrow();
        String fineId = ok(resolve(desk, out.ticketId(), "LOST", null)).get("charge").get("fineId").asString();
        assertEquals(200, post("/api/fines/" + fineId + "/pay", null, desk.access()).status());
        assertEquals(409, found(desk, newTitle(1).copyIds().get(0)).status(), "only a lost copy");
        assertEquals(404, found(desk, UUID.randomUUID()).status());
        assertEquals(403, found(out.member(), out.copyId()).status());

        Session second = staff();
        List<Res> both = race(() -> found(desk, out.copyId()), () -> found(second, out.copyId()));

        assertEquals(List.of(200, 409), both.stream().map(Res::status).sorted().toList(), () -> both.toString());
        JsonNode body = both.stream().filter(r -> r.status() == 200).findFirst().orElseThrow().body();
        assertEquals(150_000, body.get("refundedVnd").asLong());
        assertEquals(0, body.get("voidedVnd").asLong());
        assertEquals("LENDABLE", body.get("copy").get("status").asString());
        assertEquals(150_000, balance(out.account()));
        JsonNode payments = ok(get("/api/members/" + out.account().id() + "/payments", desk.access())).get("items");
        assertEquals("REFUND", payments.get(0).get("kind").asString());
        assertEquals("BALANCE", payments.get(0).get("method").asString());
        assertEquals("CREDIT", payments.get(0).get("effect").asString());
        assertEquals("LOST", payments.get(0).get("fineKind").asString());

        // Marked lost on the shelf and found once more, by the other route: nothing more comes back.
        String barcode = body.get("copy").get("barcode").asString();
        for (String status : List.of("LOST", "LENDABLE")) {
            assertEquals(200, put("/api/copies/" + out.copyId(), Map.of("barcode", barcode, "status", status), desk.access()).status());
        }
        assertEquals(150_000, balance(out.account()));
        assertEquals(1, count("select count(*) from wallet_tx where member_id = :p and kind = 'CHARGE_REFUND'", out.account().id()));
    }

    @Test
    void findingAnUnpaidLostCopyVoidsTheChargeAndKeepsTheOverdueFine() throws Exception {
        Out out = later(borrow(), Duration.ofDays(16)); // 2 days late
        Session desk = staff();
        ok(resolve(desk, out.ticketId(), "LOST", null));
        String barcode = jdbc.sql("select barcode from copy where id = :id").param("id", out.copyId()).query(String.class).single();

        // PUT from LOST to LENDABLE runs the same code.
        assertEquals(200, put("/api/copies/" + out.copyId(), Map.of("barcode", barcode, "status", "LENDABLE"), desk.access()).status());

        assertEquals(List.of("OVERDUE"), jdbc.sql("select kind from fine where member_id = :id").param("id", out.account().id())
                .query(String.class).list());
        assertEquals(0, balance(out.account()));
        assertEquals(1, count("select count(*) from audit_log where action = 'COPY_FOUND' and target = :p", out.copyId().toString()));
    }

    @Test
    void afterTheLoanIsUnlinkedFindingTheCopyRevealsNothing() throws Exception {
        Session desk = staff();
        Out out = borrow();
        String fineId = ok(resolve(desk, out.ticketId(), "LOST", null)).get("charge").get("fineId").asString();
        assertEquals(200, post("/api/fines/" + fineId + "/pay", null, desk.access()).status());
        historyOff(out);
        assertEquals(0, count("select count(*) from loan where member_id = :p", out.account().id()));

        JsonNode body = ok(found(desk, out.copyId()));

        assertEquals(0, body.get("refundedVnd").asLong());
        assertEquals(0, body.get("voidedVnd").asLong());
        assertEquals(0, balance(out.account()));
        assertEquals(0, count("select count(*) from wallet_tx where member_id = :p", out.account().id()));
    }

    @Test
    void theMaintenanceRunReportsALongOverdueLoanOnceForever() throws Exception {
        Out out = borrow();
        clock.advance(Duration.ofDays(14 + 30));
        retention.run();
        assertEquals(0, count("select count(*) from loan_report where loan_id = cast(:p as uuid)", out.loanId()), "not more than 30 days yet");
        out = later(out, Duration.ofSeconds(1));
        retention.run();
        retention.run();
        assertEquals(1, count("select count(*) from loan_report where loan_id = cast(:p as uuid)", out.loanId()));
        assertEquals(1, count("select count(*) from audit_log where action = 'LOAN_REPORT' and actor_type = 'SYSTEM' and target = :p", out.loanId()));
        JsonNode loan = ok(get("/api/me/loans", out.member().access())).get(0);
        assertEquals("SYSTEM", loan.get("report").get("source").asString());
        assertEquals("LOST", loan.get("report").get("kind").asString());
        assertEquals("CONFLICT", delete("/api/me/loans/" + out.loanId() + "/report", out.member().access()).code());

        Session desk = staff();
        ok(resolve(desk, out.ticketId(), "DISMISS", null));
        retention.run();
        assertEquals(1, count("select count(*) from loan_report where loan_id = cast(:p as uuid)", out.loanId()), "one per loan, ever");
    }

    @Test
    void withHistoryOffAReportLosesItsActorOnceTheLoanEnds() throws Exception {
        Session desk = staff();
        Out out = borrow();
        assertEquals(201, report(out, "LOST").status());
        assertEquals(204, delete("/api/me/loans/" + out.loanId() + "/report", out.member().access()).status());
        String actions = "select count(*) from audit_log where action like 'LOAN_REPORT%' and actor_id is not null and target = :p";
        assertEquals(2, count(actions, out.loanId()));
        historyOff(out); // the member's own reading rows, open loan or not
        assertEquals(0, count(actions, out.loanId()));
        assertEquals(201, report(out, "LOST").status());
        assertEquals(204, delete("/api/me/loans/" + out.loanId() + "/report", out.member().access()).status());
        assertEquals(200, post("/api/desk/tickets/" + out.ticketId() + "/return", null, desk.access()).status());
        assertEquals(0, count(actions, out.loanId()));
    }

    @Test
    void closedReservationsGoWithHistoryOffAndACardTapSeesOnlyOpenOnes() throws Exception {
        Session desk = staff();
        Account account = newMember();
        Session member = login(account);
        TitleFixture cancelled = newTitle(1);
        TitleFixture served = newTitle(1);
        TitleFixture open = newTitle(1);
        String first = reserve(member, cancelled);
        assertEquals(204, delete("/api/reservations/" + first, member.access()).status());
        reserve(member, served);
        assertEquals(201, post("/api/loans", Map.of("tagId", served.tagIds().get(0)), member.access()).status());
        reserve(member, open);
        assertEquals(3, ok(get("/api/me/reservations", member.access())).size());

        String sid = claims(member.access()).get("sid").asString();
        String tap = jwt.issue(account.id(), "MEMBER", List.of("card"), UUID.fromString(sid), member.device(), clock.instant());
        assertEquals(List.of("READY"), texts(ok(get("/api/me/reservations", tap)), "status"));
        String old = jwt.issue(account.id(), "MEMBER", List.of("pwd"), UUID.fromString(sid), member.device(),
                clock.instant().minus(Duration.ofMinutes(16)));
        assertEquals(List.of("READY"), texts(ok(get("/api/me/reservations", old)), "status"), "the rule of the history: a fresh password");

        long ticketsBefore = count("select count(*) from ticket where title_id = :p", served.titleId());
        assertEquals(200, put("/api/me/privacy", Map.of("historyEnabled", false), member.access()).status());
        assertEquals(List.of("READY"), texts(ok(get("/api/me/reservations", member.access())), "status"));
        assertEquals(0, count("select count(*) from ticket where title_id = :p", cancelled.titleId()), "the cancelled one's ticket goes too");
        assertEquals(ticketsBefore, count("select count(*) from ticket where title_id = :p", served.titleId()), "the loan keeps its ticket");

        // From now on a reservation goes the moment it closes: cancelled, served or expired.
        String openId = ok(get("/api/me/reservations", member.access())).get(0).get("reservationId").asString();
        assertEquals(204, delete("/api/reservations/" + openId, member.access()).status());
        TitleFixture next = newTitle(1);
        reserve(member, next);
        assertEquals(201, post("/api/loans", Map.of("tagId", next.tagIds().get(0)), member.access()).status());
        assertEquals(1, count("select count(*) from ticket where title_id = :p and loan_id is not null", next.titleId()));
        reserve(member, newTitle(1));
        clock.advance(Duration.ofDays(3));
        retention.run();
        assertEquals(0, count("select count(*) from reservation where member_id = :p", account.id()));
        ok(get("/api/reports/popular", staff().access()));
    }

    @Test
    void theRetentionRunDeletesOldClosedReservations() throws Exception {
        Account account = newMember();
        Session member = login(account);
        String id = reserve(member, newTitle(1));
        assertEquals(204, delete("/api/reservations/" + id, member.access()).status());
        reserve(member, newTitle(1)); // left to expire, kept while young
        clock.advance(Duration.ofDays(3));
        retention.run();
        assertEquals(2, count("select count(*) from reservation where member_id = :p", account.id()));
        clock.advance(Duration.ofDays(366));
        retention.run();
        assertEquals(0, count("select count(*) from reservation where member_id = :p", account.id()));
        assertEquals(0, count("select count(*) from ticket k join reservation r on r.id = k.reservation_id where r.member_id = :p", account.id()));
    }

    private String reserve(Session member, TitleFixture book) throws Exception {
        Res res = post("/api/reservations", Map.of("titleId", book.titleId()), member.access());
        assertEquals(201, res.status(), () -> res.body().toString());
        return res.body().get("reservationId").asString();
    }

    @Test
    void aTitleHasItsOwnReplacementPriceOrTheDefault() throws Exception {
        Session desk = staff();
        Map<String, Object> input = new HashMap<>(Map.of("isbn", "978" + String.format("%010d", Math.abs(RANDOM.nextLong() % 10_000_000_000L)),
                "title", "Priced " + randomHex(4), "authors", List.of("A"), "subjects", List.of(), "replacementPriceVnd", 200_000));
        Res created = post("/api/titles", input, desk.access());
        assertEquals(201, created.status(), () -> created.body().toString());
        String path = "/api/titles/" + created.body().get("titleId").asString();
        assertEquals(200_000, created.body().get("replacementPriceVnd").asLong());

        input.remove("replacementPriceVnd"); // the desktop app does not send it
        assertEquals(200_000, ok(put(path, input, desk.access())).get("replacementPriceVnd").asLong());
        assertEquals(200_000, ok(get("/api/desk/titles?q=" + input.get("isbn"), desk.access())).get("items").get(0)
                .get("replacementPriceVnd").asLong());
        input.put("replacementPriceVnd", null);
        assertTrue(ok(put(path, input, desk.access())).get("replacementPriceVnd").isNull());
        for (int bad : new int[] {999, 10_000_001}) {
            input.put("replacementPriceVnd", bad);
            assertEquals(400, put(path, input, desk.access()).status());
        }
        input.put("replacementPriceVnd", 80_000);
        ok(put(path, input, desk.access()));

        String copy = post(path + "/copies", Map.of("barcode", "BC-" + randomHex(6)), desk.access()).body().get("copyId").asString();
        Account account = newMember();
        JsonNode ticket = post("/api/desk/tickets", Map.of("memberId", account.id(), "copyId", copy), desk.access()).body();
        assertEquals(80_000, ticket.get("charges").get("lostVnd").asLong());
        assertEquals(24_000, ticket.get("charges").get("minorVnd").asLong());

        JsonNode policy = ok(get("/api/policy", desk.access()));
        assertEquals(150_000, policy.get("replacementDefaultVnd").asInt());
        assertEquals(30, policy.get("minorDamagePercent").asInt());
    }
}
