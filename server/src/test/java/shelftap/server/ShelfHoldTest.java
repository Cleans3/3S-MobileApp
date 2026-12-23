package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.loan.ReservationService;
import shelftap.server.member.Member;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Shelf holds (SPEC.md §6.3): with a copy on the shelf a reservation holds one at once for 48 hours, at most 5 holds per member
 * and one reservation per title, only for a verified member.
 */
class ShelfHoldTest extends IntegrationTest {
    @Autowired
    ReservationService reservationService;

    Session librarian;

    @BeforeEach
    void librarianSession() throws Exception {
        librarian = staffLogin(newStaff(Staff.Role.LIBRARIAN));
    }

    Res reserve(Session who, UUID titleId) throws Exception {
        return post("/api/reservations", Map.of("titleId", titleId.toString()), who.access());
    }

    Res reserveFromShelf(Session who, UUID titleId) throws Exception {
        return post("/api/reservations", Map.of("titleId", titleId.toString(), "expect", "SHELF"), who.access());
    }

    Res borrow(Session who, String tagId) throws Exception {
        return post("/api/loans", Map.of("tagId", tagId), who.access());
    }

    int onShelf(UUID titleId) throws Exception {
        return get("/api/titles/" + titleId, null).body().get("copiesAvailable").asInt();
    }

    JsonNode reservation(Session who, String reservationId) throws Exception {
        for (JsonNode r : get("/api/me/reservations", who.access()).body()) {
            if (r.get("reservationId").asString().equals(reservationId)) {
                return r;
            }
        }
        return null;
    }

    JsonNode holdRow(String reservationId) throws Exception {
        for (JsonNode row : get("/api/desk/holds", librarian.access()).body()) {
            if (row.get("reservationId").asString().equals(reservationId)) {
                return row;
            }
        }
        return null;
    }

    Account unverifiedMember() {
        Account a = newMember();
        Member m = members.findById(a.id()).orElseThrow();
        m.identityVerified = false;
        members.save(m);
        return a;
    }

    @Test
    void twoCopiesOnTheShelfHoldOneAtOnceForFortyEightHours() throws Exception {
        Session member = login(newMember());
        TitleFixture book = newTitle(2);

        Res held = reserve(member, book.titleId());
        assertEquals(201, held.status());
        assertEquals("READY", held.body().get("status").asString());
        assertTrue(held.body().get("fromShelf").asBoolean());
        Instant readyAt = Instant.parse(held.body().get("readyAt").asString());
        assertEquals(readyAt.plus(Duration.ofHours(48)), Instant.parse(held.body().get("holdUntil").asString()));
        assertEquals(1, onShelf(book.titleId()), "one copy left on the open shelf");

        JsonNode row = holdRow(held.body().get("reservationId").asString());
        assertNotNull(row, "the desk sees the hold, to fetch the copy");
        assertTrue(row.get("fromShelf").asBoolean());
        assertEquals("T1", row.get("shelf").asString());
        assertEquals(held.body().get("holdUntil").asString(), row.get("holdUntil").asString());
    }

    @Test
    void theLastCopyOnTheShelfIsHeldAndNoCopyQueues() throws Exception {
        TitleFixture book = newTitle(2);
        assertEquals(201, reserve(login(newMember()), book.titleId()).status(), "someone holds one: one left");
        Res last = reserve(login(newMember()), book.titleId());
        assertEquals("READY", last.body().get("status").asString(), "the last copy is held too");
        assertTrue(last.body().get("fromShelf").asBoolean());
        assertEquals(0, onShelf(book.titleId()));

        Session member = login(newMember());
        Res queued = reserve(member, book.titleId());
        assertEquals(201, queued.status(), "no copy on the shelf: the reservation queues");
        assertEquals("WAITING", queued.body().get("status").asString());
        assertFalse(queued.body().get("fromShelf").asBoolean());
        assertTrue(queued.body().get("holdUntil").isNull());
    }

    @Test
    void oneReservationPerMemberAndTitle() throws Exception {
        Session member = login(newMember());
        TitleFixture book = newTitle(3);
        assertEquals(201, reserve(member, book.titleId()).status());

        Res second = reserve(member, book.titleId());
        assertEquals(409, second.status());
        assertEquals("ALREADY_RESERVED", second.code());
        assertEquals(2, onShelf(book.titleId()));
    }

    @Test
    void fiveShelfHoldsPerMemberAtMost() throws Exception {
        Session member = login(newMember());
        for (int i = 0; i < 5; i++) {
            assertEquals(201, reserve(member, newTitle(2).titleId()).status());
        }
        Res sixth = reserve(member, newTitle(2).titleId());
        assertEquals(409, sixth.status());
        assertEquals("HOLD_LIMIT_REACHED", sixth.code());

        TitleFixture out = newTitle(1);
        assertEquals(201, borrow(login(newMember()), out.tagIds().get(0)).status());
        assertEquals(201, reserve(member, out.titleId()).status(), "the limit is on shelf holds, a queued reservation is still taken");
    }

    @Test
    void anUnverifiedMemberQueuesButDoesNotHoldFromTheShelf() throws Exception {
        Session member = login(unverifiedMember());
        Res refused = reserve(member, newTitle(2).titleId());
        assertEquals(403, refused.status());
        assertEquals("IDENTITY_NOT_VERIFIED", refused.code());

        TitleFixture out = newTitle(1);
        assertEquals(201, borrow(login(newMember()), out.tagIds().get(0)).status());
        assertEquals(201, reserve(member, out.titleId()).status());
    }

    @Test
    void anUnclaimedShelfHoldExpiresAfterFortyEightHoursAndTheCopyGoesBack() throws Exception {
        Account holderAccount = newMember();
        TitleFixture book = newTitle(2);
        String shelfHold = reserve(login(holderAccount), book.titleId()).body().get("reservationId").asString();

        // A queued hold made at the same time keeps its 3 days.
        Account waiterAccount = newMember();
        Session waiter = login(waiterAccount);
        TitleFixture queued = newTitle(1);
        String tag = queued.tagIds().get(0);
        Res loan = borrow(login(newMember()), tag);
        String waiting = reserve(waiter, queued.titleId()).body().get("reservationId").asString();
        assertEquals(200, post("/api/desk/returns", Map.of("tagId", tag), librarian.access()).status());

        // Access tokens last 15 minutes: log in again after moving the clock.
        clock.advance(Duration.ofHours(47));
        reservationService.expireHolds();
        assertEquals("READY", reservation(login(holderAccount), shelfHold).get("status").asString(), "still inside 48 hours");

        clock.advance(Duration.ofHours(2));
        assertTrue(reservationService.expireHolds() >= 1);
        assertEquals("EXPIRED", reservation(login(holderAccount), shelfHold).get("status").asString());
        assertEquals(2, onShelf(book.titleId()), "the copy is free again");
        assertEquals("READY", reservation(login(waiterAccount), waiting).get("status").asString(), "a queued hold has 3 days");
        assertNotNull(loan);
    }

    @Test
    void borrowingTheHeldCopyOrAnotherOneServesTheHold() throws Exception {
        Session member = login(newMember());
        TitleFixture book = newTitle(3);
        Res first = reserve(member, book.titleId());
        String heldCopy = holdRow(first.body().get("reservationId").asString()).get("copyId").asString();
        String heldTag = book.tagIds().get(book.copyIds().indexOf(UUID.fromString(heldCopy)));

        assertEquals(201, borrow(member, heldTag).status());
        assertEquals("FULFILLED", reservation(member, first.body().get("reservationId").asString()).get("status").asString());

        TitleFixture other = newTitle(3);
        Res second = reserve(member, other.titleId());
        String otherHeld = holdRow(second.body().get("reservationId").asString()).get("copyId").asString();
        String freeTag = null;
        for (int i = 0; i < 3; i++) {
            if (!other.copyIds().get(i).toString().equals(otherHeld)) {
                freeTag = other.tagIds().get(i);
                break;
            }
        }
        assertEquals(201, borrow(member, freeTag).status(), "another copy off the shelf");
        assertEquals("FULFILLED", reservation(member, second.body().get("reservationId").asString()).get("status").asString());
        assertEquals(2, onShelf(other.titleId()), "the held copy went back to the shelf");
    }

    @Test
    void aShelfHoldDoesNotBlockSomeoneElsesRenewal() throws Exception {
        Session reader = login(newMember());
        TitleFixture book = newTitle(3);
        Res loan = borrow(reader, book.tagIds().get(0));
        assertEquals(201, loan.status());
        assertEquals(201, reserve(login(newMember()), book.titleId()).status(), "a shelf hold: two copies were on the shelf");

        JsonNode current = get("/api/me/loans", reader.access()).body().get(0);
        assertTrue(current.get("renewable").asBoolean());
        assertEquals(200, post("/api/loans/" + loan.body().get("loanId").asString() + "/renew", Map.of(), reader.access()).status());
    }

    @Test
    void aWithdrawnHeldCopyTurnsTheShelfHoldIntoAQueuedReservation() throws Exception {
        Session member = login(newMember());
        TitleFixture book = newTitle(3);
        String reservationId = reserve(member, book.titleId()).body().get("reservationId").asString();
        UUID heldCopy = UUID.fromString(holdRow(reservationId).get("copyId").asString());

        jdbc.sql("update copy set status = 'WITHDRAWN' where id = :id").param("id", heldCopy).update();
        reservationService.copyChanged(heldCopy);

        JsonNode after = reservation(member, reservationId);
        assertEquals("READY", after.get("status").asString(), "queued again and given another free copy at once");
        assertFalse(after.get("fromShelf").asBoolean());
    }

    String tagOf(TitleFixture book, String copyId) {
        return book.tagIds().get(book.copyIds().indexOf(UUID.fromString(copyId)));
    }

    @Test
    void someoneTakingAShelfHeldCopyBorrowsItAndTheHoldMovesToAFreeCopy() throws Exception {
        Session holder = login(newMember());
        TitleFixture book = newTitle(3);
        Res held = reserve(holder, book.titleId());
        String reservationId = held.body().get("reservationId").asString();
        String heldCopy = holdRow(reservationId).get("copyId").asString();

        Res taken = borrow(login(newMember()), tagOf(book, heldCopy));
        assertEquals(201, taken.status(), "the copy in hand is lent");
        JsonNode row = holdRow(reservationId);
        assertNotNull(row, "still on the holds list");
        assertFalse(heldCopy.equals(row.get("copyId").asString()), "the hold moved to another copy");
        assertTrue(row.get("fromShelf").asBoolean());
        JsonNode after = reservation(holder, reservationId);
        assertEquals("READY", after.get("status").asString());
        assertEquals(held.body().get("readyAt").asString(), after.get("readyAt").asString(), "same start");
        assertEquals(held.body().get("holdUntil").asString(), after.get("holdUntil").asString(), "same deadline");
        assertEquals(1, onShelf(book.titleId()), "three copies: one lent, one held, one left on the shelf");
        assertEquals(1L, jdbc.sql("select count(*) from audit_log where action = 'RESERVE_SWAP' and target = :r")
                .param("r", reservationId).query(Long.class).single());

        assertEquals(201, borrow(holder, tagOf(book, row.get("copyId").asString())).status(), "the holder picks up the new copy");
        assertEquals("FULFILLED", reservation(holder, reservationId).get("status").asString());
    }

    @Test
    void withNoFreeCopyLeftTheShelfHeldCopyIsRefused() throws Exception {
        TitleFixture book = newTitle(2);
        String reservationId = reserve(login(newMember()), book.titleId()).body().get("reservationId").asString();
        String heldCopy = holdRow(reservationId).get("copyId").asString();
        String freeTag = book.tagIds().get(1 - book.copyIds().indexOf(UUID.fromString(heldCopy)));
        assertEquals(201, borrow(login(newMember()), freeTag).status(), "the last free copy goes");

        Res refused = borrow(login(newMember()), tagOf(book, heldCopy));
        assertEquals(409, refused.status());
        assertEquals("RESERVED_BY_OTHER", refused.code());
        assertEquals(heldCopy, holdRow(reservationId).get("copyId").asString(), "the hold did not move");
    }

    @Test
    void aQueuedHoldIsNeverSwapped() throws Exception {
        TitleFixture book = newTitle(2);
        Session first = login(newMember());
        Session second = login(newMember());
        assertEquals(201, borrow(first, book.tagIds().get(0)).status());
        assertEquals(201, borrow(second, book.tagIds().get(1)).status());
        Session waiter = login(newMember());
        String reservationId = reserve(waiter, book.titleId()).body().get("reservationId").asString();
        assertEquals(200, post("/api/desk/returns", Map.of("tagId", book.tagIds().get(0)), librarian.access()).status()); // held for the waiter
        assertEquals(200, post("/api/desk/returns", Map.of("tagId", book.tagIds().get(1)), librarian.access()).status()); // free: nobody else waits
        assertEquals(1, onShelf(book.titleId()));

        Res refused = borrow(login(newMember()), book.tagIds().get(0));
        assertEquals(409, refused.status());
        assertEquals("RESERVED_BY_OTHER", refused.code());
        assertEquals(book.copyIds().get(0).toString(), holdRow(reservationId).get("copyId").asString());
    }

    @Test
    void aDeskLoanSwapsTheHoldToo() throws Exception {
        TitleFixture book = newTitle(3);
        String reservationId = reserve(login(newMember()), book.titleId()).body().get("reservationId").asString();
        String heldCopy = holdRow(reservationId).get("copyId").asString();
        Account reader = newMember();
        Res lent = post("/api/desk/loans", Map.of("memberId", reader.id().toString(), "tagId", tagOf(book, heldCopy)), librarian.access());
        assertEquals(201, lent.status());
        assertFalse(heldCopy.equals(holdRow(reservationId).get("copyId").asString()));
    }

    @Test
    void twoMembersTakingTwoShelfHeldCopiesCannotBothHaveTheLastFreeCopy() throws Exception {
        TitleFixture book = newTitle(4);
        String r1 = reserve(login(newMember()), book.titleId()).body().get("reservationId").asString();
        String r2 = reserve(login(newMember()), book.titleId()).body().get("reservationId").asString();
        assertEquals(2, onShelf(book.titleId()));
        // One free copy goes, so exactly one is left for the two swaps below.
        String c1 = holdRow(r1).get("copyId").asString();
        String c2 = holdRow(r2).get("copyId").asString();
        String someFree = null;
        for (int i = 0; i < 4; i++) {
            String id = book.copyIds().get(i).toString();
            if (!id.equals(c1) && !id.equals(c2)) {
                someFree = book.tagIds().get(i);
                break;
            }
        }
        assertEquals(201, borrow(login(newMember()), someFree).status());
        assertEquals(1, onShelf(book.titleId()));

        List<Session> takers = List.of(login(newMember()), login(newMember()));
        List<String> tags = List.of(tagOf(book, c1), tagOf(book, c2));
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Res>> answers = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Session who = takers.get(i);
                String tag = tags.get(i);
                Callable<Res> call = () -> {
                    start.await();
                    return borrow(who, tag);
                };
                answers.add(pool.submit(call));
            }
            start.countDown();
            int lent = 0;
            for (Future<Res> answer : answers) {
                Res res = answer.get();
                if (res.status() == 201) {
                    lent++;
                } else {
                    assertEquals("RESERVED_BY_OTHER", res.code());
                }
            }
            assertEquals(1, lent, "one swap took the last free copy, the other was refused");
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, onShelf(book.titleId()));
        assertFalse(holdRow(r1).get("copyId").asString().equals(holdRow(r2).get("copyId").asString()), "two holds never share a copy");
    }

    @Test
    void twoMembersExpectingTheLastCopyFromTheShelfGetOneHoldAndOneCopyTaken() throws Exception {
        for (int round = 0; round < 5; round++) {
            TitleFixture book = newTitle(1);
            List<Session> members = List.of(login(newMember()), login(newMember()));
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                List<Future<Res>> answers = new ArrayList<>();
                for (Session who : members) {
                    Callable<Res> call = () -> {
                        start.await();
                        return reserveFromShelf(who, book.titleId());
                    };
                    answers.add(pool.submit(call));
                }
                start.countDown();
                int held = 0;
                int refused = 0;
                for (Future<Res> answer : answers) {
                    Res res = answer.get();
                    if (res.status() == 201) {
                        held++;
                    } else {
                        assertEquals(409, res.status());
                        assertEquals("COPY_TAKEN", res.code());
                        refused++;
                    }
                }
                assertEquals(1, held);
                assertEquals(1, refused);
                assertEquals(1L, jdbc.sql("select count(*) from reservation where title_id = :t").param("t", book.titleId())
                        .query(Long.class).single(), "the loser left nothing behind");
                assertEquals(0, onShelf(book.titleId()));
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void anExpectedShelfCopyThatIsGoneIsNotQueuedUnlessAskedAgain() throws Exception {
        TitleFixture book = newTitle(1);
        assertEquals(201, borrow(login(newMember()), book.tagIds().get(0)).status());
        Session member = login(newMember());

        Res refused = reserveFromShelf(member, book.titleId());
        assertEquals(409, refused.status());
        assertEquals("COPY_TAKEN", refused.code());
        assertEquals(0, get("/api/me/reservations", member.access()).body().size());

        Res queued = reserve(member, book.titleId());
        assertEquals("WAITING", queued.body().get("status").asString());
    }

    @Test
    void anUnknownExpectValueIsRefused() throws Exception {
        Res res = post("/api/reservations", Map.of("titleId", newTitle(1).titleId().toString(), "expect", "QUEUE"),
                login(newMember()).access());
        assertEquals(400, res.status());
        assertEquals("VALIDATION_FAILED", res.code());
    }
}
