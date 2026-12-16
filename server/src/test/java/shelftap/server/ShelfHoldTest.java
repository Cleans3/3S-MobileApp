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
 * Shelf holds (SPEC.md §6.3): with two or more copies on the shelf a reservation holds one at once for 48 hours, one copy always
 * stays on the shelf, at most 5 holds per member and 2 of one title, only for a verified member.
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
        assertEquals(1, onShelf(book.titleId()), "one copy stays on the open shelf");

        JsonNode row = holdRow(held.body().get("reservationId").asString());
        assertNotNull(row, "the desk sees the hold, to fetch the copy");
        assertTrue(row.get("fromShelf").asBoolean());
        assertEquals("T1", row.get("shelf").asString());
        assertEquals(held.body().get("holdUntil").asString(), row.get("holdUntil").asString());
    }

    @Test
    void theLastCopyOnTheShelfIsNotHeldAndNoCopyQueues() throws Exception {
        Session member = login(newMember());
        TitleFixture book = newTitle(2);
        assertEquals(201, reserve(login(newMember()), book.titleId()).status(), "someone holds one: one left");

        Res refused = reserve(member, book.titleId());
        assertEquals(409, refused.status());
        assertEquals("COPY_AVAILABLE", refused.code());

        assertEquals(201, borrow(login(newMember()), book.tagIds().get(1)).status()); // the copy left (the first one is held)
        Res queued = reserve(member, book.titleId());
        assertEquals(201, queued.status(), "no copy on the shelf: the reservation queues");
        assertEquals("WAITING", queued.body().get("status").asString());
        assertFalse(queued.body().get("fromShelf").asBoolean());
        assertTrue(queued.body().get("holdUntil").isNull());
    }

    @Test
    void twoCopiesOfOneTitleAtMost() throws Exception {
        Session member = login(newMember());
        TitleFixture book = newTitle(5);
        assertEquals(201, reserve(member, book.titleId()).status());
        assertEquals(201, reserve(member, book.titleId()).status(), "a second copy of the same title");
        assertEquals(3, onShelf(book.titleId()));

        Res third = reserve(member, book.titleId());
        assertEquals(409, third.status());
        assertEquals("HOLD_LIMIT_REACHED", third.code());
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
        Session holder = login(newMember());
        TitleFixture book = newTitle(2);
        String shelfHold = reserve(holder, book.titleId()).body().get("reservationId").asString();

        // A queued hold made at the same time keeps its 3 days.
        Session waiter = login(newMember());
        TitleFixture queued = newTitle(1);
        String tag = queued.tagIds().get(0);
        Res loan = borrow(login(newMember()), tag);
        String waiting = reserve(waiter, queued.titleId()).body().get("reservationId").asString();
        assertEquals(200, post("/api/desk/returns", Map.of("tagId", tag), librarian.access()).status());

        clock.advance(Duration.ofHours(47));
        reservationService.expireHolds();
        assertEquals("READY", reservation(holder, shelfHold).get("status").asString(), "still inside 48 hours");

        clock.advance(Duration.ofHours(2));
        assertTrue(reservationService.expireHolds() >= 1);
        assertEquals("EXPIRED", reservation(holder, shelfHold).get("status").asString());
        assertEquals(2, onShelf(book.titleId()), "the copy is free again");
        assertEquals("READY", reservation(waiter, waiting).get("status").asString(), "a queued hold has 3 days");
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

    @Test
    void twoMembersCannotBothTakeTheSecondToLastCopy() throws Exception {
        TitleFixture book = newTitle(2);
        List<Session> members = List.of(login(newMember()), login(newMember()));
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Res>> answers = new ArrayList<>();
            for (Session who : members) {
                Callable<Res> call = () -> {
                    start.await();
                    return reserve(who, book.titleId());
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
                    assertEquals("COPY_AVAILABLE", res.code());
                    refused++;
                }
            }
            assertEquals(1, held);
            assertEquals(1, refused);
            assertEquals(1, onShelf(book.titleId()), "one copy always stays");
        } finally {
            pool.shutdownNow();
        }
    }
}
