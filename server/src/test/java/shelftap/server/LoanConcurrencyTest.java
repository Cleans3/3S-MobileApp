package shelftap.server;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.loan.LoanService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Concurrent circulation against a real PostgreSQL. The same account is logged in on several devices (each login is
 * a new deviceId), and every case fires its calls from separate threads at once, many rounds each, because a race
 * that fails one run in fifty still has to fail here. A thread that does not finish in 60 s counts as a deadlock;
 * HTTP 5xx (including a database deadlock victim, which surfaces as INTERNAL_ERROR) fails the round.
 */
class LoanConcurrencyTest extends IntegrationTest {
    static final int ROUNDS = 25;
    static final int RACE_ROUNDS = 100;

    @Autowired
    LoanService loanService;
    @Autowired
    DataSource dataSource;

    // --- a. one member, two devices, one tag ---

    @Test
    void oneMemberOnTwoDevicesTappingOneTagGetsExactlyOneLoan() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Account account = newMember(); // a fresh member per round, so earlier rounds' loans cannot reach the limit
            Session phoneA = login(account);
            Session phoneB = login(account);
            TitleFixture book = newTitle(1);
            String tag = book.tagIds().get(0);

            List<Res> results = race(List.of(() -> checkout(phoneA, tag), () -> checkout(phoneB, tag)));

            assertNo5xx(results, round);
            assertEquals(1, count(results, 201), "round " + round + ": " + summary(results));
            assertEquals(1, countCode(results, "ALREADY_BORROWED_BY_YOU"), "round " + round + ": " + summary(results));
            assertEquals(1, openLoansOnCopy(book.copyIds().get(0)), "round " + round);
            assertEquals(1, openLoansOfMemberOnCopy(account.id(), book.copyIds().get(0)), "round " + round);
        }
    }

    // --- b. two members, one tag ---

    @Test
    void twoMembersTappingOneTagExactlyOneWins() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Session first = login(newMember());
            Session second = login(newMember());
            TitleFixture book = newTitle(1);
            String tag = book.tagIds().get(0);

            List<Res> results = race(List.of(() -> checkout(first, tag), () -> checkout(second, tag)));

            assertNo5xx(results, round);
            assertEquals(1, count(results, 201), "round " + round + ": " + summary(results));
            assertEquals(1, countCode(results, "COPY_NOT_AVAILABLE"), "round " + round + ": " + summary(results));
            assertEquals(1, openLoansOnCopy(book.copyIds().get(0)), "round " + round);
        }
    }

    // --- c. one slot left, two different books ---

    @Test
    void oneSlotLeftAndTwoBooksAtOnceNeverExceedsTheLimit() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Account account = newMember();
            Session phoneA = login(account);
            Session phoneB = login(account);
            TitleFixture owned = newTitle(4);
            for (String tag : owned.tagIds()) {
                assertEquals(201, checkout(phoneA, tag).status(), "setup, round " + round);
            }
            TitleFixture next = newTitle(2);
            String tagA = next.tagIds().get(0);
            String tagB = next.tagIds().get(1);

            List<Res> results = race(List.of(() -> checkout(phoneA, tagA), () -> checkout(phoneB, tagB)));

            assertNo5xx(results, round);
            assertEquals(1, count(results, 201), "round " + round + ": " + summary(results));
            assertEquals(1, countCode(results, "LOAN_LIMIT_REACHED"), "round " + round + ": " + summary(results));
            assertEquals(5, openLoansOfMember(account.id()), "round " + round);
        }
    }

    // --- d. renew with one renewal left ---

    @Test
    void twoDevicesRenewingTheSameLoanGetOneRenewal() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Account account = newMember();
            Session phoneA = login(account);
            Session phoneB = login(account);
            JsonNodeLoan loan = JsonNodeLoan.of(checkout(phoneA, newTitle(1).tagIds().get(0)));
            String path = "/api/loans/" + loan.id + "/renew";

            List<Res> results = race(List.of(() -> post(path, null, phoneA.access()), () -> post(path, null, phoneB.access())));

            assertNo5xx(results, round);
            assertEquals(1, count(results, 200), "round " + round + ": " + summary(results));
            assertEquals(1, countCode(results, "RENEWAL_NOT_ALLOWED"), "round " + round + ": " + summary(results));
            assertEquals(1, jdbc.sql("select renewals from loan where id = :id").param("id", loan.id).query(Integer.class).single(), "round " + round);
            Instant due = jdbc.sql("select due_at from loan where id = :id").param("id", loan.id).query(java.time.OffsetDateTime.class).single().toInstant();
            assertEquals(loan.dueAt.plus(Duration.ofDays(14)), due, "round " + round + ": due date moved once, not twice");
        }
    }

    // --- e. two desks return the same loan ---

    @Test
    void twoDesksReturningTheSameOverdueLoanChargeOneFine() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Account account = newMember();
            UUID loanId = overdueLoan(account, 3);

            List<Outcome> results = raceCalls(List.of(() -> checkIn(loanId), () -> checkIn(loanId)));

            assertEquals(1, results.stream().filter(Outcome::ok).count(), "round " + round + ": " + results);
            List<Outcome> losers = results.stream().filter(o -> !o.ok()).toList();
            assertEquals(1, losers.size(), "round " + round);
            assertEquals(ErrorCode.VALIDATION_FAILED, losers.get(0).code(), "round " + round + ": " + losers.get(0));
            assertEquals("loan already returned", losers.get(0).detail(), "round " + round);
            assertEquals(1, jdbc.sql("select count(*) from fine where loan_id = :id").param("id", loanId).query(Long.class).single(), "round " + round);
            assertEquals(3000, jdbc.sql("select sum(amount_vnd) from fine where loan_id = :id").param("id", loanId).query(Long.class).single(), "round " + round);
            assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'LOAN_RETURN' and target = :t")
                    .param("t", loanId.toString()).query(Long.class).single(), "round " + round + ": one audit row for one return");
        }
    }

    @Test
    void threeDesksReturningTheSameLoanChargeOneFine() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            UUID loanId = overdueLoan(newMember(), 2);
            List<Outcome> results = raceCalls(List.of(() -> checkIn(loanId), () -> checkIn(loanId), () -> checkIn(loanId)));
            assertEquals(1, results.stream().filter(Outcome::ok).count(), "round " + round + ": " + results);
            assertEquals(1, jdbc.sql("select count(*) from fine where loan_id = :id").param("id", loanId).query(Long.class).single(), "round " + round);
        }
    }

    // --- f. checkout and return on the same copy with a reservation waiting ---

    /**
     * One copy, out to a holder. A waiting member and a stranger tap the tag while the desk returns the copy.
     * Whatever the interleaving: no deadlock, the stranger never gets it, and the reservation is neither lost
     * nor duplicated (READY and held, or FULFILLED and the member holds the loan, never both or neither).
     */
    @Test
    void returnVersusCheckoutOnTheSameCopyDoesNotDeadlockOrLoseTheReservation() throws Exception {
        int fulfilled = 0;
        int held = 0;
        for (int round = 0; round < RACE_ROUNDS; round++) {
            Account holder = newMember();
            Account waiting = newMember();
            Session waitingPhone = login(waiting);
            Session strangerPhone = login(newMember());
            TitleFixture book = newTitle(1);
            String tag = book.tagIds().get(0);
            UUID copy = book.copyIds().get(0);
            UUID loanId = JsonNodeLoan.of(checkout(login(holder), tag)).id;
            UUID reservation = reserve(waitingPhone, book);

            List<Outcome> results = raceCalls(List.of(() -> checkIn(loanId), () -> asOutcome(checkout(waitingPhone, tag)),
                    () -> asOutcome(checkout(strangerPhone, tag))));

            for (Outcome o : results) {
                assertTrue(o.ok() || o.code() != null, "round " + round + ": unexpected failure " + o);
                assertFalse(o.code() == ErrorCode.INTERNAL_ERROR, "round " + round + ": " + o);
            }
            assertTrue(results.get(0).ok(), "the return must succeed: " + results.get(0));
            assertFalse(results.get(2).ok(), "round " + round + ": the stranger must never get a copy held for someone else: " + results.get(2));
            assertEquals(1, reservationCount(book), "round " + round + ": reservation neither lost nor duplicated");
            String status = reservationStatus(reservation);
            if (results.get(1).ok()) {
                assertEquals("FULFILLED", status, "round " + round);
                assertEquals(1, openLoansOfMemberOnCopy(waiting.id(), copy), "round " + round);
                assertEquals(null, reservationHeldCopy(reservation), "round " + round);
                fulfilled++;
            } else {
                assertEquals("READY", status, "round " + round + ": " + results);
                assertEquals(copy, reservationHeldCopy(reservation), "round " + round);
                assertEquals(0, openLoansOnCopy(copy), "round " + round);
                held++;
            }
        }
        System.out.println("[f-same-copy] " + RACE_ROUNDS + " rounds: member won the copy " + fulfilled + "x, copy held for member " + held + "x");
    }

    /**
     * A title with two copies. The holder's copy X is being returned while the waiting member borrows the other
     * copy Y, and a second member waits behind. Serial outcomes are either the member is fulfilled and the second
     * waiter gets X, or X is held for the first waiter. A lost update shows up as the first waiter fulfilled while
     * X is free yet the second waiter still WAITING, so nobody is told about X.
     */
    @Test
    void returnVersusBorrowingTheOtherCopyDoesNotLosePromotions() throws Exception {
        int anomalies = 0;
        List<String> seen = new ArrayList<>();
        for (int round = 0; round < RACE_ROUNDS; round++) {
            TitleFixture book = newTitle(2);
            Session waitingPhone = login(newMember());
            UUID loanId = JsonNodeLoan.of(checkout(login(newMember()), book.tagIds().get(0))).id;
            UUID otherCopyLoan = JsonNodeLoan.of(checkout(login(newMember()), book.tagIds().get(1))).id;
            UUID first = reserve(waitingPhone, book);
            UUID second = reserve(login(newMember()), book);
            freeBehindTheQueue(otherCopyLoan);

            List<Outcome> results = raceCalls(List.of(() -> checkIn(loanId), () -> asOutcome(checkout(waitingPhone, book.tagIds().get(1)))));

            assertTrue(results.get(0).ok(), "round " + round + ": " + results);
            assertTrue(results.get(1).ok(), "round " + round + ": " + results);
            String state = reservationStatus(first) + "/" + reservationStatus(second);
            seen.add(state);
            // Either order ends the same way: the first waiter borrowed Y (served), and X, which the return held for them, goes to the second.
            if (!state.equals("FULFILLED/READY")) {
                anomalies++;
            }
        }
        System.out.println("[f-other-copy] " + RACE_ROUNDS + " rounds, states " + tally(seen) + ", anomalies " + anomalies);
        assertEquals(0, anomalies, "lost update on reservation: " + tally(seen));
    }

    /**
     * Same lost update, forced to happen: a side connection holds the reservation row while both transactions get
     * as far as updating it, so the return's write is queued first and the borrow's stale write lands after it.
     */
    @Test
    void forcedInterleavingReturnThenBorrowOverwritesThePromotion() throws Exception {
        TitleFixture book = newTitle(2);
        Session waitingPhone = login(newMember());
        UUID loanId = JsonNodeLoan.of(checkout(login(newMember()), book.tagIds().get(0))).id;
        UUID otherCopyLoan = JsonNodeLoan.of(checkout(login(newMember()), book.tagIds().get(1))).id;
        UUID first = reserve(waitingPhone, book);
        UUID second = reserve(login(newMember()), book);
        freeBehindTheQueue(otherCopyLoan);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            blocker.createStatement().execute("select id from reservation where id = '" + first + "' for update");
            Future<Outcome> returned = pool.submit(() -> checkIn(loanId));
            awaitLockWaiters(1);
            Future<Outcome> borrowed = pool.submit(() -> asOutcome(checkout(waitingPhone, book.tagIds().get(1))));
            awaitLockWaiters(2);
            blocker.rollback();
            assertTrue(returned.get(30, TimeUnit.SECONDS).ok());
            assertTrue(borrowed.get(30, TimeUnit.SECONDS).ok());
        } finally {
            pool.shutdownNow();
        }
        String state = reservationStatus(first) + "/" + reservationStatus(second);
        assertEquals("FULFILLED/READY", state, "lost update or stale hold");
    }

    // --- helpers ---

    Res checkout(Session who, String tagId) throws Exception {
        return post("/api/loans", Map.of("tagId", tagId), who.access());
    }

    /**
     * Ends a loan straight in the database, with no hand-out to the queue: the state these races start from, members waiting beside a
     * free copy. The API no longer leaves it (a free copy is held for the queue, and a title with a free copy cannot be reserved);
     * only the hourly sweep repairs it, so the borrow and return paths must still be safe against it.
     */
    void freeBehindTheQueue(UUID loanId) {
        jdbc.sql("update loan set returned_at = now() where id = :id").param("id", loanId).update();
    }

    UUID reserve(Session who, TitleFixture book) throws Exception {
        Res res = post("/api/reservations", Map.of("titleId", book.titleId().toString()), who.access());
        assertEquals(201, res.status());
        return UUID.fromString(res.body().get("reservationId").asString());
    }

    /** A loan taken through the API and then back-dated, so it is `daysLate` started days overdue (the fine counts started days). */
    UUID overdueLoan(Account account, int daysLate) throws Exception {
        JsonNodeLoan loan = JsonNodeLoan.of(checkout(login(account), newTitle(1).tagIds().get(0)));
        jdbc.sql("update loan set due_at = :due where id = :id")
                .param("due", java.time.OffsetDateTime.ofInstant(clock.instant().minus(Duration.ofDays(daysLate)).plus(Duration.ofHours(12)), java.time.ZoneOffset.UTC))
                .param("id", loan.id).update();
        return loan.id;
    }

    record JsonNodeLoan(UUID id, Instant dueAt) {
        static JsonNodeLoan of(Res res) {
            assertEquals(201, res.status(), "checkout in setup: " + res.body());
            return new JsonNodeLoan(UUID.fromString(res.body().get("loanId").asString()), Instant.parse(res.body().get("dueAt").asString()));
        }
    }

    record Outcome(boolean ok, ErrorCode code, String detail, Throwable error) {
        @Override
        public String toString() {
            return ok ? "OK" : error != null ? "ERROR " + error : code + " (" + detail + ")";
        }
    }

    Outcome checkIn(UUID loanId) {
        try {
            loanService.checkIn(loanId);
            return new Outcome(true, null, null, null);
        } catch (ApiException e) {
            return new Outcome(false, e.code, e.getMessage(), null);
        } catch (RuntimeException e) {
            return new Outcome(false, null, null, e);
        }
    }

    Outcome asOutcome(Res res) {
        return res.status() < 300 ? new Outcome(true, null, null, null)
                : new Outcome(false, ErrorCode.valueOf(res.code()), res.body().path("detail").asText(), null);
    }

    long count(List<Res> results, int status) {
        return results.stream().filter(r -> r.status() == status).count();
    }

    long countCode(List<Res> results, String code) {
        return results.stream().filter(r -> r.status() == 409 && r.code().equals(code)).count();
    }

    String summary(List<Res> results) {
        return results.stream().map(r -> r.status() + " " + r.code()).toList().toString();
    }

    void assertNo5xx(List<Res> results, int round) {
        for (Res r : results) {
            assertTrue(r.status() < 500, "round " + round + ": server error " + r.status() + " " + r.body());
        }
    }

    long openLoansOnCopy(UUID copy) {
        return jdbc.sql("select count(*) from loan where copy_id = :c and returned_at is null").param("c", copy).query(Long.class).single();
    }

    long openLoansOfMemberOnCopy(UUID member, UUID copy) {
        return jdbc.sql("select count(*) from loan where copy_id = :c and member_id = :m and returned_at is null")
                .param("c", copy).param("m", member).query(Long.class).single();
    }

    long openLoansOfMember(UUID member) {
        return jdbc.sql("select count(*) from loan where member_id = :m and returned_at is null").param("m", member).query(Long.class).single();
    }

    long reservationCount(TitleFixture book) {
        return jdbc.sql("select count(*) from reservation where title_id = :t").param("t", book.titleId()).query(Long.class).single();
    }

    String reservationStatus(UUID id) {
        return jdbc.sql("select status from reservation where id = :id").param("id", id).query(String.class).single();
    }

    UUID reservationHeldCopy(UUID id) {
        return jdbc.sql("select held_copy_id from reservation where id = :id").param("id", id).query(UUID.class).optional().orElse(null);
    }

    String tally(List<String> states) {
        return states.stream().collect(java.util.stream.Collectors.groupingBy(s -> s, java.util.TreeMap::new, java.util.stream.Collectors.counting())).toString();
    }

    /** Blocks until `n` backend sessions are waiting on a row lock. */
    void awaitLockWaiters(int n) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            long waiting = jdbc.sql("select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()")
                    .query(Long.class).single();
            if (waiting >= n) {
                return;
            }
            Thread.sleep(20);
        }
        fail("fewer than " + n + " transactions reached the row lock");
    }

    <T> List<T> race(List<Callable<T>> calls) throws Exception {
        return raceCalls(calls);
    }

    /** Fires all calls at once from separate threads; a call still running after 60 s is reported as a hang (deadlock). */
    <T> List<T> raceCalls(List<Callable<T>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch ready = new CountDownLatch(calls.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : calls) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.call();
                }));
            }
            ready.await();
            go.countDown();
            List<T> out = new ArrayList<>();
            for (Future<T> f : futures) {
                try {
                    out.add(f.get(60, TimeUnit.SECONDS));
                } catch (TimeoutException e) {
                    fail("a call did not finish in 60 s: probable deadlock");
                }
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }
}
