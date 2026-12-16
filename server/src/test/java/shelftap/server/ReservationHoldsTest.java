package shelftap.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.loan.ReservationService;
import shelftap.server.member.Staff;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reservations as the desk sees them: a return tells the desk who the copy is held for, the holds shelf is listed, a copy added
 * or made lendable goes to whoever waits, a held copy that leaves the stock gives its reservation back to the queue, and nobody
 * reserves the last copy on the shelf (shelf holds, with two or more copies there: ShelfHoldTest).
 */
class ReservationHoldsTest extends IntegrationTest {
    @Autowired
    ReservationService reservationService;

    Session librarian;

    @BeforeEach
    void librarianSession() throws Exception {
        librarian = staffLogin(newStaff(Staff.Role.LIBRARIAN));
    }

    Res borrow(Session who, String tagId) throws Exception {
        return post("/api/loans", Map.of("tagId", tagId), who.access());
    }

    Res reserve(Session who, UUID titleId) throws Exception {
        return post("/api/reservations", Map.of("titleId", titleId.toString()), who.access());
    }

    JsonNode reservationOf(Session who) throws Exception {
        return get("/api/me/reservations", who.access()).body().get(0);
    }

    JsonNode holdFor(String reservationId) throws Exception {
        Res holds = get("/api/desk/holds", librarian.access());
        assertEquals(200, holds.status());
        for (JsonNode row : holds.body()) {
            if (row.get("reservationId").asString().equals(reservationId)) {
                return row;
            }
        }
        return null;
    }

    @Test
    void theLastCopyOnTheShelfCannotBeReserved() throws Exception {
        Session member = login(newMember());
        TitleFixture book = newTitle(2);
        assertEquals(201, borrow(login(newMember()), book.tagIds().get(0)).status());

        Res refused = reserve(member, book.titleId());
        assertEquals(409, refused.status());
        assertEquals("COPY_AVAILABLE", refused.code());
        assertEquals(0, get("/api/me/reservations", member.access()).body().size());

        assertEquals(201, borrow(login(newMember()), book.tagIds().get(1)).status());
        assertEquals(201, reserve(member, book.titleId()).status(), "every copy is out: the reservation queues");
    }

    @Test
    void aDeskReturnSaysWhoTheCopyIsNowHeldForAndTheHoldsShelfListsIt() throws Exception {
        Account waiterAccount = newMember();
        Session waiter = login(waiterAccount);
        TitleFixture book = newTitle(1);
        String tag = book.tagIds().get(0);
        assertEquals(201, borrow(login(newMember()), tag).status());
        String reservationId = reserve(waiter, book.titleId()).body().get("reservationId").asString();

        Res returned = post("/api/desk/returns", Map.of("tagId", tag), librarian.access());
        assertEquals(200, returned.status());
        assertTrue(returned.body().get("held").asBoolean());
        JsonNode heldFor = returned.body().get("heldFor");
        assertEquals(reservationId, heldFor.get("reservationId").asString());
        assertEquals(waiterAccount.id().toString(), heldFor.get("memberId").asString());
        assertEquals("Test Member", heldFor.get("fullName").asString());
        Instant readyAt = Instant.parse(reservationOf(waiter).get("readyAt").asString());
        assertEquals(readyAt.plus(Duration.ofDays(3)), Instant.parse(heldFor.get("holdUntil").asString()), "held for the pickup window");

        JsonNode row = holdFor(reservationId);
        assertTrue(row != null, "the held copy is on the holds shelf");
        assertEquals(book.title(), row.get("title").asString());
        assertEquals(book.copyIds().get(0).toString(), row.get("copyId").asString());
        assertEquals("T1", row.get("shelf").asString());
        assertEquals(waiterAccount.id().toString(), row.get("memberId").asString());

        assertEquals(201, borrow(waiter, tag).status());
        assertEquals(null, holdFor(reservationId), "picked up: off the holds shelf");
    }

    @Test
    void aReturnNobodyWaitsForIsNotHeld() throws Exception {
        TitleFixture book = newTitle(1);
        String tag = book.tagIds().get(0);
        assertEquals(201, borrow(login(newMember()), tag).status());
        Res returned = post("/api/desk/returns", Map.of("tagId", tag), librarian.access());
        assertFalse(returned.body().get("held").asBoolean());
        assertTrue(returned.body().get("heldFor").isNull());
    }

    @Test
    void aMemberReturningAHeldCopyLearnsItIsHeldButNotForWhom() throws Exception {
        Session reader = login(newMember());
        TitleFixture book = newTitle(1);
        String tag = book.tagIds().get(0);
        assertEquals(201, borrow(reader, tag).status());
        assertEquals(201, reserve(login(newMember()), book.titleId()).status());

        Res returned = post("/api/me/returns", Map.of("tagId", tag), reader.access());
        assertEquals(200, returned.status());
        assertTrue(returned.body().get("held").asBoolean());
        assertTrue(returned.body().get("heldFor").isNull(), "another member's name is not the reader's business");
    }

    @Test
    void theHoldsShelfIsForStaffOnly() throws Exception {
        Res asMember = get("/api/desk/holds", login(newMember()).access());
        assertEquals(403, asMember.status());
        assertEquals(401, get("/api/desk/holds", null).status());
    }

    @Test
    void aNewCopyGoesToTheOldestWaitingReservationAtOnce() throws Exception {
        TitleFixture book = newTitle(1);
        assertEquals(201, borrow(login(newMember()), book.tagIds().get(0)).status());
        Session first = login(newMember());
        Session second = login(newMember());
        reserve(first, book.titleId());
        reserve(second, book.titleId());

        Res created = post("/api/titles/" + book.titleId() + "/copies",
                Map.of("barcode", "B-" + randomHex(5), "tagId", randomHex(8)), librarian.access());
        assertEquals(201, created.status());

        JsonNode ready = reservationOf(first);
        assertEquals("READY", ready.get("status").asString());
        assertEquals(created.body().get("copyId").asString(), holdFor(ready.get("reservationId").asString()).get("copyId").asString());
        assertEquals("WAITING", reservationOf(second).get("status").asString());
        assertEquals(0, get("/api/titles/" + book.titleId(), null).body().get("copiesAvailable").asInt(), "the new copy is held, not free");
    }

    @Test
    void aWithdrawnHeldCopyPutsTheReservationBackInTheQueueAndALendableOneServesIt() throws Exception {
        TitleFixture book = newTitle(1);
        String tag = book.tagIds().get(0);
        UUID copyId = book.copyIds().get(0);
        assertEquals(201, borrow(login(newMember()), tag).status());
        Session first = login(newMember());
        Session second = login(newMember());
        reserve(first, book.titleId());
        reserve(second, book.titleId());
        assertEquals(200, post("/api/desk/returns", Map.of("tagId", tag), librarian.access()).status());
        assertEquals("READY", reservationOf(first).get("status").asString());

        Map<String, Object> lost = Map.of("barcode", barcodeOf(copyId), "tagId", tag, "status", "LOST");
        assertEquals(200, put("/api/copies/" + copyId, lost, librarian.access()).status());
        JsonNode back = reservationOf(first);
        assertEquals("WAITING", back.get("status").asString(), "no copy to hold any more");
        assertTrue(back.get("readyAt").isNull());
        assertEquals("WAITING", reservationOf(second).get("status").asString());

        Map<String, Object> found = Map.of("barcode", barcodeOf(copyId), "tagId", tag, "status", "LENDABLE");
        assertEquals(200, put("/api/copies/" + copyId, found, librarian.access()).status());
        assertEquals("READY", reservationOf(first).get("status").asString(), "the copy is found: the first in the queue gets it, still first");
        assertEquals("WAITING", reservationOf(second).get("status").asString());
    }

    @Test
    void theMaintenanceSweepHoldsAFreeCopyAWaitingReservationMissed() throws Exception {
        TitleFixture book = newTitle(1);
        assertEquals(201, borrow(login(newMember()), book.tagIds().get(0)).status());
        Session waiter = login(newMember());
        reserve(waiter, book.titleId());
        // A copy that appears without going through the API (an import, a fix in the database): nobody handed it out.
        jdbc.sql("insert into copy (id, title_id, barcode, tag_id, shelf, status) values (:id, :title, :barcode, :tag, 'T1', 'LENDABLE')")
                .param("id", UUID.randomUUID()).param("title", book.titleId()).param("barcode", "BC-" + randomHex(6)).param("tag", randomHex(8)).update();
        assertEquals("WAITING", reservationOf(waiter).get("status").asString());

        assertTrue(reservationService.holdFreeCopiesEverywhere() >= 1, "other tests may leave free copies of their own");
        assertEquals("READY", reservationOf(waiter).get("status").asString());
    }

    private String barcodeOf(UUID copyId) {
        return jdbc.sql("select barcode from copy where id = :id").param("id", copyId).query(String.class).single();
    }
}
