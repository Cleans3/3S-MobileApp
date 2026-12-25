package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.loan.Retention;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static shelftap.server.member.Staff.Role.LIBRARIAN;

/** server/API.md "Tickets": the record a reservation or a loan carries, what the desk does with it, and what it may not reveal. */
class TicketTest extends IntegrationTest {
    @Autowired
    Retention retention;

    private Session staff() throws Exception {
        return staffLogin(newStaff(LIBRARIAN));
    }

    private JsonNode reserve(Session member, UUID titleId) throws Exception {
        Res res = post("/api/reservations", Map.of("titleId", titleId), member.access());
        assertEquals(201, res.status(), () -> res.body().toString());
        return res.body();
    }

    private JsonNode tickets(Session staff, String query) throws Exception {
        Res res = get("/api/desk/tickets?" + query, staff.access());
        assertEquals(200, res.status(), () -> res.body().toString());
        return res.body().get("items");
    }

    private JsonNode one(Session staff, String query) throws Exception {
        JsonNode items = tickets(staff, query);
        assertEquals(1, items.size(), items::toString);
        return items.get(0);
    }

    private static List<String> codes(JsonNode problems) {
        List<String> codes = new ArrayList<>();
        problems.forEach(p -> codes.add(p.get("code").asString()));
        return codes;
    }

    private String barcode(UUID copyId) {
        return jdbc.sql("select barcode from copy where id = :id").param("id", copyId).query(String.class).single();
    }

    private static List<Res> race(List<Callable<Res>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Res>> futures = new ArrayList<>();
            for (Callable<Res> call : calls) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return call.call();
                }));
            }
            go.countDown();
            List<Res> results = new ArrayList<>();
            for (Future<Res> f : futures) {
                results.add(f.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aReservationCarriesItsTicketIntoTheLoanAndOnlyTheCodeFindsItOnceClosed() throws Exception {
        Session desk = staff();
        Account account = newMember();
        Session member = login(account);
        TitleFixture book = newTitle(1);

        JsonNode reservation = reserve(member, book.titleId());
        String code = reservation.get("ticketCode").asString();
        assertTrue(code.matches("PM-\\d{6,}"), code);

        JsonNode ready = one(desk, "memberId=" + account.id());
        assertEquals("READY", ready.get("status").asString());
        assertEquals("RESERVATION", ready.get("source").asString());
        assertEquals(account.id().toString(), ready.get("memberId").asString());
        assertEquals(barcode(book.copyIds().get(0)), ready.get("barcode").asString());
        assertNotNull(ready.get("holdUntil").asString());
        String ticketId = ready.get("ticketId").asString();

        // The phone's own checkout serves the same ticket.
        Res loan = post("/api/loans", Map.of("tagId", book.tagIds().get(0)), member.access());
        assertEquals(201, loan.status(), () -> loan.body().toString());
        assertEquals(code, loan.body().get("ticketCode").asString());
        assertTrue(get("/api/me/reservations", member.access()).body().get(0).get("ticketCode").isNull());
        JsonNode out = one(desk, "memberId=" + account.id());
        assertEquals(ticketId, out.get("ticketId").asString());
        assertEquals("BORROWED", out.get("status").asString());
        assertTrue(out.get("reservationId").isNull());

        for (String q : List.of(code, code.replace("PM-0", "pm"), "est Member",
                barcode(book.copyIds().get(0)), book.tagIds().get(0), book.title(), account.id().toString())) {
            assertTrue(tickets(desk, "size=50&q=" + q).toString().contains(ticketId), q);
        }

        Res back = post("/api/desk/tickets/" + ticketId + "/return", null, desk.access());
        assertEquals(200, back.status(), () -> back.body().toString());
        assertTrue(!back.body().get("loan").get("returnedAt").isNull(), () -> back.body().toString());
        assertEquals("CONFLICT", post("/api/desk/tickets/" + ticketId + "/return", null, desk.access()).code());
        assertEquals("CONFLICT", post("/api/desk/tickets/" + ticketId + "/cancel", null, desk.access()).code());
        assertEquals("CONFLICT", post("/api/desk/tickets/" + ticketId + "/hand-over", Map.of(), desk.access()).code());

        JsonNode closed = one(desk, "q=" + code);
        assertEquals("RETURNED", closed.get("status").asString());
        assertTrue(closed.get("memberId").isNull());
        assertTrue(closed.get("memberName").isNull());
        assertTrue(get("/api/desk/tickets/" + ticketId, desk.access()).body().get("memberId").isNull());
        assertEquals(0, tickets(desk, "memberId=" + account.id()).size());
        assertEquals(0, tickets(desk, "memberId=" + account.id() + "&q=" + code).size());
        assertEquals(0, tickets(desk, "q=" + account.id()).size());
        assertEquals(0, tickets(desk, "q=" + barcode(book.copyIds().get(0))).size());
    }

    @Test
    void aReturnedLoanCannotBeTracedThroughItsTicket() throws Exception {
        Session desk = staff();
        Account account = newMember();
        Session member = login(account);
        TitleFixture book = newTitle(1);
        reserve(member, book.titleId());
        String ticketId = one(desk, "memberId=" + account.id()).get("ticketId").asString();
        clock.advance(Duration.ofMinutes(3));
        assertEquals(200, post("/api/desk/tickets/" + ticketId + "/hand-over", Map.of(), desk.access()).status());

        Session fresh = login(account);
        assertEquals(200, put("/api/me/privacy", Map.of("historyEnabled", false), fresh.access()).status());
        assertEquals(200, post("/api/desk/tickets/" + ticketId + "/return", null, desk.access()).status());

        assertEquals(0, jdbc.sql("select count(*) from loan where member_id = :m").param("m", account.id()).query(Long.class).single());
        assertEquals(1, jdbc.sql("select count(*) from ticket k join loan l on l.id = k.loan_id where k.id = :id and l.member_id is null"
                + " and k.created_at = l.out_at").param("id", UUID.fromString(ticketId)).query(Long.class).single(),
                "the ticket keeps no reservation time that would point back at the member");
        assertTrue(get("/api/desk/tickets/" + ticketId, desk.access()).body().get("memberId").isNull());

        // Erasure: the reservation rows go (and take an open ticket with them), the anonymous loan's ticket stays.
        TitleFixture other = newTitle(1);
        reserve(fresh, other.titleId());
        String openTicket = one(desk, "memberId=" + account.id()).get("ticketId").asString();
        assertEquals(204, post("/api/me/erasure", Map.of("password", account.password()), login(account).access()).status());
        assertEquals("NOT_FOUND", get("/api/desk/tickets/" + openTicket, desk.access()).code());
        assertEquals("RETURNED", get("/api/desk/tickets/" + ticketId, desk.access()).body().get("status").asString());
    }

    /** A returned ticket born from a reservation, its member keeping history: the reservation time is still on it. */
    private UUID returnedReservationTicket(Account account) throws Exception {
        Session desk = staff();
        TitleFixture book = newTitle(1);
        reserve(login(account), book.titleId());
        String ticket = one(desk, "memberId=" + account.id()).get("ticketId").asString();
        clock.advance(Duration.ofMinutes(3));
        assertEquals(200, post("/api/desk/tickets/" + ticket + "/hand-over", Map.of(), desk.access()).status());
        assertEquals(200, post("/api/desk/tickets/" + ticket + "/return", null, desk.access()).status());
        UUID id = UUID.fromString(ticket);
        assertEquals(1, reservationsAtTheTicketsTime(id, account), "kept while the member keeps history");
        return id;
    }

    private long reservationsAtTheTicketsTime(UUID ticket, Account account) {
        return jdbc.sql("select count(*) from ticket k join reservation r on r.title_id = k.title_id and r.placed_at = k.created_at"
                + " where k.id = :id and r.member_id = :m").param("id", ticket).param("m", account.id()).query(Long.class).single();
    }

    private void assertNothingLeadsToTheMember(UUID ticket, Account account) throws Exception {
        assertEquals(1, jdbc.sql("select count(*) from ticket k join loan l on l.id = k.loan_id where k.id = :id and l.member_id is null"
                + " and k.created_at = l.out_at").param("id", ticket).query(Long.class).single());
        assertEquals(0, reservationsAtTheTicketsTime(ticket, account), "the ticket's time no longer matches the reservation");
        Session desk = staff();
        JsonNode closed = get("/api/desk/tickets/" + ticket, desk.access()).body();
        assertTrue(closed.get("memberId").isNull() && closed.get("memberName").isNull(), closed::toString);
        String code = closed.get("code").asString();
        assertTrue(one(desk, "q=" + code).get("memberId").isNull());
        assertEquals(0, tickets(desk, "q=" + code + "&memberId=" + account.id()).size());
        Res found = get("/api/members?q=" + code, desk.access());
        assertEquals(200, found.status(), () -> found.body().toString());
        assertEquals(0, found.body().get("items").size(), () -> found.body().toString());
    }

    @Test
    void turningHistoryOffLaterTakesTheReservationTimeOffTheTicket() throws Exception {
        Account account = newMember();
        UUID ticket = returnedReservationTicket(account);
        assertEquals(200, put("/api/me/privacy", Map.of("historyEnabled", false), login(account).access()).status());
        assertNothingLeadsToTheMember(ticket, account);
    }

    @Test
    void theRetentionRunTakesTheReservationTimeOffTheTicket() throws Exception {
        Account account = newMember();
        UUID ticket = returnedReservationTicket(account);
        clock.advance(Duration.ofDays(366));
        retention.run();
        assertNothingLeadsToTheMember(ticket, account);
    }

    @Test
    void checkNamesEveryProblemAndTheCheckoutTheFirst() throws Exception {
        Session desk = staff();
        Account account = newMember();
        TitleFixture books = newTitle(3);
        TitleFixture wanted = newTitle(1);
        for (int i = 0; i < 3; i++) {
            assertEquals(201, post("/api/desk/tickets", Map.of("memberId", account.id(), "copyId", books.copyIds().get(i)), desk.access()).status());
        }
        clock.advance(Duration.ofDays(16));
        jdbc.sql("update member set identity_verified = false, fee_paid_until = :d where id = :id")
                .param("d", LocalDate.now(clock).minusDays(2)).param("id", account.id()).update();
        desk = staff();

        LocalDate tooLate = LocalDate.now(clock).plusDays(15);
        Res check = post("/api/desk/tickets/check", Map.of("memberId", account.id(), "copyId", books.copyIds().get(0), "dueDate", tooLate.toString()),
                desk.access());
        assertEquals(200, check.status(), () -> check.body().toString());
        assertEquals(false, check.body().get("ok").asBoolean());
        assertEquals(List.of("IDENTITY_NOT_VERIFIED", "MEMBERSHIP_FEE_DUE", "OVERDUE_LOAN"), codes(check.body().get("member")));
        assertEquals(100_000, check.body().get("member").get(1).get("amountVnd").asLong());
        assertEquals(3, check.body().get("member").get(2).get("count").asInt());
        assertEquals(List.of("ALREADY_BORROWED_BY_YOU"), codes(check.body().get("copy")));
        assertEquals(List.of("VALIDATION_FAILED"), codes(check.body().get("date")));
        assertEquals(tooLate.minusDays(1).toString(), check.body().get("date").get(0).get("until").asString());

        Res refused = post("/api/desk/tickets", Map.of("memberId", account.id(), "copyId", wanted.copyIds().get(0)), desk.access());
        assertEquals("IDENTITY_NOT_VERIFIED", refused.code());
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'LOAN_OUT' and target = :t and outcome = 'DENIED_IDENTITY_NOT_VERIFIED'")
                .param("t", wanted.copyIds().get(0).toString()).query(Long.class).single());
    }

    @Test
    void checkRefusesASuspendedMemberAndTheListFiltersByStatusMemberAndTitle() throws Exception {
        Session desk = staff();
        Account account = newMember();
        TitleFixture book = newTitle(2);
        assertEquals(201, post("/api/desk/tickets", Map.of("memberId", account.id(), "copyId", book.copyIds().get(0)), desk.access()).status());
        assertEquals(1, tickets(desk, "status=BORROWED&size=50&memberId=" + account.id()).size());
        assertEquals(1, tickets(desk, "status=BORROWED&size=50&titleId=" + book.titleId()).size());
        assertEquals(0, tickets(desk, "status=READY&titleId=" + book.titleId()).size());

        assertEquals(204, put("/api/members/" + account.id() + "/status", Map.of("status", "SUSPENDED"), desk.access()).status());
        Res check = post("/api/desk/tickets/check", Map.of("memberId", account.id()), desk.access());
        assertEquals(List.of("FORBIDDEN"), codes(check.body().get("member")), () -> check.body().toString());
    }

    @Test
    void theDeskLendsAnUntaggedCopyForAChosenPeriod() throws Exception {
        Session desk = staff();
        Account account = newMember();
        TitleFixture book = newTitle(1);
        jdbc.sql("update copy set tag_id = null where id = :id").param("id", book.copyIds().get(0)).update();
        LocalDate today = LocalDate.now(clock);
        for (LocalDate bad : List.of(today, today.plusDays(15))) {
            assertEquals("VALIDATION_FAILED", post("/api/desk/tickets",
                    Map.of("memberId", account.id(), "copyId", book.copyIds().get(0), "dueDate", bad.toString()), desk.access()).code());
        }
        Res created = post("/api/desk/tickets", Map.of("memberId", account.id(), "copyId", book.copyIds().get(0), "dueDate",
                today.plusDays(3).toString()), desk.access());
        assertEquals(201, created.status(), () -> created.body().toString());
        assertEquals("BORROWED", created.body().get("status").asString());
        assertEquals("DESK", created.body().get("source").asString());
        assertTrue(created.body().get("dueAt").asString().startsWith(today.plusDays(3).toString()));

        clock.advance(Duration.ofDays(4));
        desk = staff();
        JsonNode overdue = one(desk, "status=OVERDUE&memberId=" + account.id());
        assertEquals(1, overdue.get("overdueDays").asInt());
        assertEquals(1000, overdue.get("fineDueVnd").asInt());
    }

    @Test
    void aWaitingTicketIsHandedOverWithAFreeCopyAndCancelPassesTheHoldOn() throws Exception {
        Session desk = staff();
        TitleFixture book = newTitle(1);
        Account first = newMember();
        Account second = newMember();
        Account third = newMember();
        reserve(login(first), book.titleId());
        reserve(login(second), book.titleId());
        reserve(login(third), book.titleId());
        String waiting = one(desk, "status=WAITING&memberId=" + second.id()).get("ticketId").asString();

        assertEquals("VALIDATION_FAILED", post("/api/desk/tickets/" + waiting + "/hand-over", Map.of(), desk.access()).code());
        assertEquals("RESERVED_BY_OTHER", post("/api/desk/tickets/" + waiting + "/hand-over",
                Map.of("copyId", book.copyIds().get(0)), desk.access()).code());
        assertEquals("VALIDATION_FAILED", post("/api/desk/tickets/" + waiting + "/hand-over",
                Map.of("copyId", newTitle(1).copyIds().get(0)), desk.access()).code());

        String held = one(desk, "status=READY&memberId=" + first.id()).get("ticketId").asString();
        assertEquals(204, post("/api/desk/tickets/" + held + "/cancel", null, desk.access()).status());
        assertEquals("CANCELLED", get("/api/desk/tickets/" + held, desk.access()).body().get("status").asString());
        assertEquals("READY", get("/api/desk/tickets/" + waiting, desk.access()).body().get("status").asString());

        Res handed = post("/api/desk/tickets/" + waiting + "/hand-over", Map.of(), desk.access());
        assertEquals(200, handed.status(), () -> handed.body().toString());
        assertEquals(waiting, handed.body().get("ticketId").asString());
        assertEquals("BORROWED", handed.body().get("status").asString());
    }

    @Test
    void twoDesksHandingOverOneTicketOneWins() throws Exception {
        Session a = staff();
        Session b = staff();
        for (int round = 0; round < 5; round++) {
            TitleFixture book = newTitle(2);
            Account account = newMember();
            reserve(login(account), book.titleId());
            String ticket = one(a, "memberId=" + account.id()).get("ticketId").asString();
            List<Res> results = race(List.of(
                    () -> post("/api/desk/tickets/" + ticket + "/hand-over", Map.of(), a.access()),
                    () -> post("/api/desk/tickets/" + ticket + "/hand-over", Map.of("copyId", book.copyIds().get(1)), b.access())));
            assertEquals(1, results.stream().filter(r -> r.status() == 200).count(), () -> results.toString());
            assertEquals(1, results.stream().filter(r -> r.status() == 409 && r.code().equals("CONFLICT")).count(), () -> results.toString());
            assertEquals(1, jdbc.sql("select count(*) from loan where member_id = :m").param("m", account.id()).query(Long.class).single());
        }
    }

    @Test
    void ticketsAreStaffOnlyAndAnUnknownFilterIsRefused() throws Exception {
        assertEquals("FORBIDDEN", get("/api/desk/tickets", login(newMember()).access()).code());
        assertEquals("TOKEN_INVALID", get("/api/desk/tickets", null).code());
        assertEquals("VALIDATION_FAILED", get("/api/desk/tickets?status=LOST", staff().access()).code());
    }
}
