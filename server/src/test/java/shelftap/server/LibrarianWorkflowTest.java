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
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for the librarian phone workflow, holds shelf staging, exit check,
 * barcode-based returns, optional auto-generated barcodes, tag enrolment, kiosk-only returns,
 * and race conditions (design.md §C, round2-gemini.md).
 */
class LibrarianWorkflowTest extends IntegrationTest {
    @Autowired
    ReservationService reservationService;

    Account librarianAccount;
    Session librarian;

    @BeforeEach
    void setUp() throws Exception {
        librarianAccount = newStaff(Staff.Role.LIBRARIAN);
        librarian = staffLogin(librarianAccount);
    }

    private String barcodeOf(UUID copyId) {
        return jdbc.sql("select barcode from copy where id = :id").param("id", copyId).query(String.class).single();
    }

    private String isbnOf(UUID titleId) {
        return jdbc.sql("select isbn from title where id = :id").param("id", titleId).query(String.class).single();
    }

    private record MemberCard(String cardId, JCardSimCard applet) {}

    private MemberCard issueCard(Account member) throws Exception {
        Res issued = post("/api/cards", Map.of("memberId", member.id().toString()), librarian.access());
        assertEquals(201, issued.status());
        String cardId = issued.body().get("cardId").asString();
        byte[] adminKey = Base64.getDecoder().decode(issued.body().get("adminKey").asString());
        JCardSimCard applet = new JCardSimCard(cardId, adminKey);
        byte[][] key = applet.publicKey();
        assertEquals(204, put("/api/cards/" + cardId + "/public-key",
                Map.of("modulus", Base64.getEncoder().encodeToString(key[0]),
                        "exponent", Base64.getEncoder().encodeToString(key[1])), librarian.access()).status());
        return new MemberCard(cardId, applet);
    }

    private Session pinLogin(MemberCard card) throws Exception {
        String nonce = post("/api/cards/" + card.cardId() + "/challenge", null, null).body().get("nonce").asString();
        byte[] sig = card.applet().signPin(Base64.getDecoder().decode(nonce));
        UUID kiosk = UUID.randomUUID();
        Res auth = post("/api/cards/" + card.cardId() + "/auth", Map.of(
                "nonce", nonce, "signature", Base64.getEncoder().encodeToString(sig),
                "deviceId", kiosk.toString(), "mode", "CARD_PIN"), null);
        assertEquals(200, auth.status(), auth.body().toString());
        return new Session(auth.body().get("accessToken").asString(), auth.body().get("refreshToken").asString(), kiosk, auth.body());
    }

    private Session plainCardLogin(MemberCard card) throws Exception {
        String nonce = post("/api/cards/" + card.cardId() + "/challenge", null, null).body().get("nonce").asString();
        byte[] sig = card.applet().sign(Base64.getDecoder().decode(nonce));
        UUID phone = UUID.randomUUID();
        trustDevice(card.cardId(), phone);
        Res auth = post("/api/cards/" + card.cardId() + "/auth", Map.of(
                "nonce", nonce, "signature", Base64.getEncoder().encodeToString(sig),
                "deviceId", phone.toString()), null);
        assertEquals(200, auth.status(), auth.body().toString());
        return new Session(auth.body().get("accessToken").asString(), auth.body().get("refreshToken").asString(), phone, auth.body());
    }

    private JsonNode holdRowFor(String reservationId) throws Exception {
        Res holds = get("/api/desk/holds", librarian.access());
        assertEquals(200, holds.status());
        for (JsonNode row : holds.body()) {
            if (row.get("reservationId").asString().equals(reservationId)) {
                return row;
            }
        }
        return null;
    }

    // --- GET /api/desk/lookup ---

    @Test
    void lookupMatchesTagBarcodeAndIsbnWithoutMemberData() throws Exception {
        TitleFixture book = newTitle("Lookup Book", 1);
        UUID copyId = book.copyIds().get(0);
        String tag = book.tagIds().get(0);
        String barcode = barcodeOf(copyId);
        String isbn = isbnOf(book.titleId());
        String hyphenatedIsbn = isbn.substring(0, 3) + "-" + isbn.substring(3);

        // Lowercase tag + whitespace trimmed and uppercased for tag match
        Res byLowerTag = call(withToken(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/desk/lookup")
                .param("code", " " + tag.toLowerCase() + " "), librarian.access()));
        assertEquals(200, byLowerTag.status());
        assertEquals(book.titleId().toString(), byLowerTag.body().get("titleId").asString());
        assertEquals("Lookup Book", byLowerTag.body().get("title").asString());
        assertFalse(byLowerTag.body().toString().contains("memberId"));
        assertFalse(byLowerTag.body().toString().contains("fullName"));
        JsonNode copy = byLowerTag.body().get("copy");
        assertEquals(copyId.toString(), copy.get("copyId").asString());
        assertEquals(barcode, copy.get("barcode").asString());
        assertEquals(tag, copy.get("tagId").asString());
        assertEquals("OPEN_SHELF", copy.get("belongs").asString());
        assertFalse(copy.get("onLoan").asBoolean());
        assertFalse(copy.get("onHoldsShelf").asBoolean());
        assertTrue(copy.get("dueAt").isNull());
        assertTrue(copy.get("hold").isNull());

        // Barcode match (exact case, trimmed)
        Res byBarcode = call(withToken(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/desk/lookup")
                .param("code", " " + barcode + " "), librarian.access()));
        assertEquals(200, byBarcode.status());
        assertEquals(copyId.toString(), byBarcode.body().get("copy").get("copyId").asString());

        // ISBN match (hyphens stripped) returns copy=null
        Res byIsbn = get("/api/desk/lookup?code=" + hyphenatedIsbn, librarian.access());
        assertEquals(200, byIsbn.status());
        assertEquals(book.titleId().toString(), byIsbn.body().get("titleId").asString());
        assertTrue(byIsbn.body().get("copy").isNull());

        // On loan -> READER with dueAt, no member data
        Account reader = newMember();
        assertEquals(201, post("/api/loans", Map.of("tagId", tag), login(reader).access()).status());
        Res loaned = get("/api/desk/lookup?code=" + tag, librarian.access());
        assertEquals("READER", loaned.body().get("copy").get("belongs").asString());
        assertTrue(loaned.body().get("copy").get("onLoan").asBoolean());
        assertFalse(loaned.body().get("copy").get("dueAt").isNull());
        assertFalse(loaned.body().toString().contains(reader.id().toString()));
        assertFalse(loaned.body().toString().contains("Test Member"));

        // Return then hold -> HOLDS_SHELF with hold summary and no member data
        assertEquals(200, post("/api/desk/returns", Map.of("tagId", tag), librarian.access()).status());
        String resId = post("/api/reservations", Map.of("titleId", book.titleId().toString()), login(reader).access())
                .body().get("reservationId").asString();
        Res held = get("/api/desk/lookup?code=" + tag, librarian.access());
        assertEquals("HOLDS_SHELF", held.body().get("copy").get("belongs").asString());
        JsonNode holdNode = held.body().get("copy").get("hold");
        assertEquals(resId, holdNode.get("reservationId").asString());
        assertTrue(holdNode.get("ticketCode").asString().startsWith("PM-"));
        assertTrue(holdNode.get("fromShelf").asBoolean());
        assertFalse(holdNode.get("holdUntil").isNull());
        assertFalse(held.body().toString().contains(reader.id().toString()));
        assertFalse(held.body().toString().contains("Test Member"));

        // Withdraw -> OFF_SHELF
        assertEquals(200, put("/api/copies/" + copyId, Map.of("barcode", barcode, "tagId", tag, "status", "WITHDRAWN"), librarian.access()).status());
        assertEquals("OFF_SHELF", get("/api/desk/lookup?code=" + tag, librarian.access()).body().get("copy").get("belongs").asString());

        // Unknown / bad / auth
        assertEquals(404, get("/api/desk/lookup?code=NO-SUCH-CODE", librarian.access()).status());
        assertEquals(400, call(withToken(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/desk/lookup")
                .param("code", "  "), librarian.access())).status());
        assertEquals(400, get("/api/desk/lookup?code=" + "X".repeat(41), librarian.access()).status());
        assertEquals(403, get("/api/desk/lookup?code=" + tag, login(reader).access()).status());
        assertEquals(401, get("/api/desk/lookup?code=" + tag, null).status());
    }

    // --- POST /api/desk/exit-check ---

    @Test
    void exitCheckReportsLoanStatusWithoutMemberDataAndAuditsCopyId() throws Exception {
        TitleFixture book = newTitle("Exit Check Book", 1);
        UUID copyId = book.copyIds().get(0);
        String tag = book.tagIds().get(0);
        String barcode = barcodeOf(copyId);
        Account reader = newMember();

        Res off = post("/api/desk/exit-check", Map.of("code", tag.toLowerCase()), librarian.access());
        assertEquals(200, off.status());
        assertEquals(copyId.toString(), off.body().get("copyId").asString());
        assertEquals("Exit Check Book", off.body().get("title").asString());
        assertEquals(barcode, off.body().get("barcode").asString());
        assertFalse(off.body().get("onLoan").asBoolean());
        assertFalse(off.body().toString().contains("memberId"));

        assertEquals(201, post("/api/loans", Map.of("tagId", tag), login(reader).access()).status());
        Res on = post("/api/desk/exit-check", Map.of("code", barcode), librarian.access());
        assertEquals(200, on.status());
        assertTrue(on.body().get("onLoan").asBoolean());
        assertFalse(on.body().toString().contains(reader.id().toString()));

        assertEquals(1L, jdbc.sql("select count(*) from audit_log where action = 'EXIT_CHECK' and target = :c and outcome = 'NOT_ON_LOAN'")
                .param("c", copyId.toString()).query(Long.class).single());
        assertEquals(1L, jdbc.sql("select count(*) from audit_log where action = 'EXIT_CHECK' and target = :c and outcome = 'ON_LOAN'")
                .param("c", copyId.toString()).query(Long.class).single());
        // Neither tag nor barcode is written as target.
        assertEquals(0L, jdbc.sql("select count(*) from audit_log where action = 'EXIT_CHECK' and target in (:t, :b)")
                .param("t", tag).param("b", barcode).query(Long.class).single());

        assertEquals(404, post("/api/desk/exit-check", Map.of("code", "UNKNOWN"), librarian.access()).status());
        assertEquals(400, post("/api/desk/exit-check", Map.of("code", "  "), librarian.access()).status());
        assertEquals(403, post("/api/desk/exit-check", Map.of("code", tag), login(reader).access()).status());
        assertEquals(401, post("/api/desk/exit-check", Map.of("code", tag), null).status());
    }

    // --- Holds shelf staging, unstaging, to-clear, HoldRow & Reservation fields ---

    @Test
    void holdsShelfStagingMovesUnstagedShelfHoldAndBlocksSwapAndKeepsDeadline() throws Exception {
        TitleFixture book = newTitle("Staged Book", 3);
        Session holder = login(newMember());
        Res res = post("/api/reservations", Map.of("titleId", book.titleId().toString()), holder.access());
        assertEquals(201, res.status());
        String reservationId = res.body().get("reservationId").asString();
        String readyAt = res.body().get("readyAt").asString();
        String holdUntil = res.body().get("holdUntil").asString();

        // Before staging: Reservation carries barcode and shelf, onHoldsShelf=false
        assertFalse(res.body().get("onHoldsShelf").asBoolean());
        assertNotNull(res.body().get("barcode").asString());
        assertEquals("T1", res.body().get("shelf").asString());

        JsonNode beforeHold = holdRowFor(reservationId);
        assertNotNull(beforeHold);
        assertFalse(beforeHold.get("onHoldsShelf").asBoolean());
        assertTrue(beforeHold.get("ticketCode").asString().startsWith("PM-"));
        UUID origCopyId = UUID.fromString(beforeHold.get("copyId").asString());
        assertEquals(book.tagIds().get(book.copyIds().indexOf(origCopyId)), beforeHold.get("tagId").asString());

        // Pick a different free copy and stage it: hold moves to this free copy!
        UUID freeCopyId = book.copyIds().stream().filter(id -> !id.equals(origCopyId)).findFirst().orElseThrow();
        String freeBarcode = barcodeOf(freeCopyId);
        String freeTag = book.tagIds().get(book.copyIds().indexOf(freeCopyId));

        Res staged = post("/api/desk/holds-shelf", Map.of("code", freeBarcode), librarian.access());
        assertEquals(200, staged.status());
        assertEquals(freeCopyId.toString(), staged.body().get("copyId").asString());
        assertTrue(staged.body().get("onHoldsShelf").asBoolean());
        assertEquals(readyAt, staged.body().get("readyAt").asString(), "readyAt must not change on staging");
        assertEquals(holdUntil, staged.body().get("holdUntil").asString(), "holdUntil must not change on staging");
        assertTrue(staged.body().get("ticketCode").asString().startsWith("PM-"));

        // Repeat staging is 200 idempotent
        Res repeat = post("/api/desk/holds-shelf", Map.of("code", freeTag), librarian.access());
        assertEquals(200, repeat.status());
        assertEquals(freeCopyId.toString(), repeat.body().get("copyId").asString());

        // Old copy is back on OPEN_SHELF
        assertEquals("OPEN_SHELF", get("/api/desk/lookup?code=" + barcodeOf(origCopyId), librarian.access()).body().get("copy").get("belongs").asString());

        // Member Reservation now says onHoldsShelf=true, barcode=new copy, shelf=null
        JsonNode memberRes = get("/api/me/reservations", holder.access()).body().get(0);
        assertTrue(memberRes.get("onHoldsShelf").asBoolean());
        assertEquals(freeBarcode, memberRes.get("barcode").asString());
        assertTrue(memberRes.get("shelf").isNull());

        // Staged copy is NEVER swapped even though two other copies are free!
        Session walkIn = login(newMember());
        Res blockedSwap = post("/api/loans", Map.of("tagId", freeTag), walkIn.access());
        assertEquals(409, blockedSwap.status());
        assertEquals("RESERVED_BY_OTHER", blockedSwap.code());

        // Cannot put staged copy back to open shelf while READY hold holds it
        Res cannotUnshelve = post("/api/desk/open-shelf", Map.of("code", freeBarcode), librarian.access());
        assertEquals(409, cannotUnshelve.status());
        assertEquals("CONFLICT", cannotUnshelve.code());

        // Audit row recorded with copyId
        assertTrue(jdbc.sql("select count(*) from audit_log where action = 'HOLD_SHELVE' and target = :c")
                .param("c", freeCopyId.toString()).query(Long.class).single() >= 1);

        // No unstaged hold left: staging the third copy returns 409 CONFLICT
        UUID thirdCopy = book.copyIds().stream().filter(id -> !id.equals(origCopyId) && !id.equals(freeCopyId)).findFirst().orElseThrow();
        assertEquals(409, post("/api/desk/holds-shelf", Map.of("code", barcodeOf(thirdCopy)), librarian.access()).status());

        // Lending the staged copy to its holder clears holds_shelf_at and removes it from to-clear
        assertEquals(201, post("/api/loans", Map.of("tagId", freeTag), holder.access()).status());
        assertEquals("READER", get("/api/desk/lookup?code=" + freeBarcode, librarian.access()).body().get("copy").get("belongs").asString());
        assertFalse(get("/api/desk/lookup?code=" + freeBarcode, librarian.access()).body().get("copy").get("onHoldsShelf").asBoolean());
        assertFalse(get("/api/desk/holds/to-clear", librarian.access()).body().toString().contains(freeCopyId.toString()));

        // Fulfilled reservation has barcode=null, shelf=null, onHoldsShelf=false
        JsonNode fulfilled = get("/api/me/reservations", holder.access()).body().get(0);
        assertEquals("FULFILLED", fulfilled.get("status").asString());
        assertFalse(fulfilled.get("onHoldsShelf").asBoolean());
        assertTrue(fulfilled.get("barcode").isNull());
        assertTrue(fulfilled.get("shelf").isNull());
    }

    @Test
    void expiredOrCancelledStagedCopyAppearsInToClearAndOpenShelfClearsIt() throws Exception {
        TitleFixture book = newTitle("To Clear Book", 1);
        UUID copyId = book.copyIds().get(0);
        String barcode = barcodeOf(copyId);
        // Replace tag with null to verify nullable tagId in to-clear
        assertEquals(200, put("/api/copies/" + copyId, Map.of("barcode", barcode, "status", "LENDABLE"), librarian.access()).status());

        Session holder = login(newMember());
        String reservationId = post("/api/reservations", Map.of("titleId", book.titleId().toString()), holder.access())
                .body().get("reservationId").asString();
        assertEquals(200, post("/api/desk/holds-shelf", Map.of("code", barcode), librarian.access()).status());

        // Cancel hold -> copy stays marked on holds shelf until staff puts it back
        assertEquals(204, delete("/api/reservations/" + reservationId, holder.access()).status());

        Res toClear = get("/api/desk/holds/to-clear", librarian.access());
        assertEquals(200, toClear.status());
        JsonNode item = null;
        for (JsonNode candidate : toClear.body()) {
            if (candidate.get("copyId").asString().equals(copyId.toString())) {
                item = candidate;
                break;
            }
        }
        assertNotNull(item, "cancelled staged copy must appear in to-clear");
        assertEquals(copyId.toString(), item.get("copyId").asString());
        assertEquals(barcode, item.get("barcode").asString());
        assertTrue(item.get("tagId").isNull());
        assertFalse(item.toString().contains("memberId"));

        // Put back on open shelf
        Res unshelved = post("/api/desk/open-shelf", Map.of("code", barcode), librarian.access());
        assertEquals(200, unshelved.status());
        assertFalse(unshelved.body().get("onHoldsShelf").asBoolean());
        assertEquals("OPEN_SHELF", unshelved.body().get("belongs").asString());

        // Repeat is 200
        assertEquals(200, post("/api/desk/open-shelf", Map.of("code", barcode), librarian.access()).status());
        assertFalse(get("/api/desk/holds/to-clear", librarian.access()).body().toString().contains(copyId.toString()));
        assertTrue(jdbc.sql("select count(*) from audit_log where action = 'HOLD_UNSHELVE' and target = :c")
                .param("c", copyId.toString()).query(Long.class).single() >= 1);
    }

    @Test
    void lostOrWithdrawnClearsHoldsShelfAtAndNeverResurrectsOnFound() throws Exception {
        TitleFixture book = newTitle("Lost Staged Book", 1);
        UUID copyId = book.copyIds().get(0);
        String barcode = barcodeOf(copyId);
        Session holder = login(newMember());
        post("/api/reservations", Map.of("titleId", book.titleId().toString()), holder.access());
        assertEquals(200, post("/api/desk/holds-shelf", Map.of("code", barcode), librarian.access()).status());

        assertEquals(200, put("/api/copies/" + copyId, Map.of("barcode", barcode, "status", "LOST"), librarian.access()).status());
        assertFalse(get("/api/desk/lookup?code=" + barcode, librarian.access()).body().get("copy").get("onHoldsShelf").asBoolean());
        assertFalse(get("/api/desk/holds/to-clear", librarian.access()).body().toString().contains(copyId.toString()));

        // Found again -> onHoldsShelf remains false!
        assertEquals(200, post("/api/desk/copies/" + copyId + "/found", null, librarian.access()).status());
        assertFalse(get("/api/desk/lookup?code=" + barcode, librarian.access()).body().get("copy").get("onHoldsShelf").asBoolean());
    }

    @Test
    void holdsShelfRejectsLoanedOrNonLendableCopy() throws Exception {
        TitleFixture book = newTitle(2);
        UUID c1 = book.copyIds().get(0);
        UUID c2 = book.copyIds().get(1);
        assertEquals(201, post("/api/loans", Map.of("tagId", book.tagIds().get(0)), login(newMember()).access()).status());
        assertEquals(409, post("/api/desk/holds-shelf", Map.of("code", barcodeOf(c1)), librarian.access()).status());

        assertEquals(200, put("/api/copies/" + c2, Map.of("barcode", barcodeOf(c2), "status", "WITHDRAWN"), librarian.access()).status());
        assertEquals(409, post("/api/desk/holds-shelf", Map.of("code", barcodeOf(c2)), librarian.access()).status());
    }

    // --- Partial unique index flush order (expire, cancel, lend) ---

    @Test
    void partialUniqueIndexSurvivesExpireCancelAndLendPromoteNext() throws Exception {
        // 1. Expire -> promoteNext
        TitleFixture b1 = newTitle(1);
        Session h1 = login(newMember());
        Session w1 = login(newMember());
        post("/api/reservations", Map.of("titleId", b1.titleId().toString()), h1.access());
        String w1Id = post("/api/reservations", Map.of("titleId", b1.titleId().toString()), w1.access()).body().get("reservationId").asString();
        clock.advance(Duration.ofHours(49));
        assertTrue(reservationService.expireHolds() >= 1);
        librarian = staffLogin(librarianAccount);
        assertEquals("READY", holdRowFor(w1Id).get("reservationId").asString().equals(w1Id) ? "READY" : "NO");

        // 2. Cancel -> promoteNext
        TitleFixture b2 = newTitle(1);
        Session h2 = login(newMember());
        Session w2 = login(newMember());
        String h2Id = post("/api/reservations", Map.of("titleId", b2.titleId().toString()), h2.access()).body().get("reservationId").asString();
        String w2Id = post("/api/reservations", Map.of("titleId", b2.titleId().toString()), w2.access()).body().get("reservationId").asString();
        assertEquals(204, delete("/api/reservations/" + h2Id, h2.access()).status());
        assertNotNull(holdRowFor(w2Id));

        // 3. Lend another copy -> promoteNext on freed copy
        TitleFixture b4 = newTitle(2);
        Session h4 = login(newMember());
        Account w4Account = newMember();
        String h4Id = post("/api/reservations", Map.of("titleId", b4.titleId().toString()), h4.access()).body().get("reservationId").asString();
        UUID h4Copy = UUID.fromString(holdRowFor(h4Id).get("copyId").asString());
        String freeTag4 = b4.tagIds().get(1 - b4.copyIds().indexOf(h4Copy));
        UUID w4Id = UUID.randomUUID();
        jdbc.sql("insert into reservation (id, title_id, member_id, placed_at, status, from_shelf) values (:id, :t, :m, now(), 'WAITING', false)")
                .param("id", w4Id).param("t", b4.titleId()).param("m", w4Account.id()).update();
        Res lentOther = post("/api/loans", Map.of("tagId", freeTag4), h4.access());
        assertEquals(201, lentOther.status());
        assertNotNull(holdRowFor(w4Id.toString()), "freed copy moved cleanly to waiter without unique index error");

        // 4. DB partial unique index directly refuses two READY reservations on the same held_copy_id
        TitleFixture b5 = newTitle(1);
        UUID c5 = b5.copyIds().get(0);
        Account m5a = newMember();
        Account m5b = newMember();
        jdbc.sql("insert into reservation (id, title_id, member_id, placed_at, ready_at, held_copy_id, status, from_shelf) "
                        + "values (:id, :t, :m, now(), now(), :c, 'READY', false)")
                .param("id", UUID.randomUUID()).param("t", b5.titleId()).param("m", m5a.id()).param("c", c5).update();
        assertThrowsDbUnique(() -> jdbc.sql("insert into reservation (id, title_id, member_id, placed_at, ready_at, held_copy_id, status, from_shelf) "
                        + "values (:id, :t, :m, now(), now(), :c, 'READY', false)")
                .param("id", UUID.randomUUID()).param("t", b5.titleId()).param("m", m5b.id()).param("c", c5).update());
    }

    private void assertThrowsDbUnique(Runnable action) {
        try {
            action.run();
            throw new AssertionError("expected unique constraint violation");
        } catch (org.springframework.dao.DataIntegrityViolationException expected) {
            // ok
        }
    }

    // --- Race tests ---

    @Test
    void twoConcurrentFreeCopyStagingsResultInExactlyOneWinner() throws Exception {
        for (int round = 0; round < 5; round++) {
            TitleFixture book = newTitle(3);
            Session holder = login(newMember());
            String resId = post("/api/reservations", Map.of("titleId", book.titleId().toString()), holder.access())
                    .body().get("reservationId").asString();
            UUID heldCopy = UUID.fromString(holdRowFor(resId).get("copyId").asString());
            List<String> freeBarcodes = book.copyIds().stream()
                    .filter(id -> !id.equals(heldCopy))
                    .map(this::barcodeOf)
                    .toList();

            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                List<Future<Res>> futures = new ArrayList<>();
                for (String bc : freeBarcodes) {
                    Callable<Res> c = () -> {
                        start.await();
                        return post("/api/desk/holds-shelf", Map.of("code", bc), librarian.access());
                    };
                    futures.add(pool.submit(c));
                }
                start.countDown();
                int ok = 0;
                int conflict = 0;
                for (Future<Res> f : futures) {
                    Res r = f.get();
                    if (r.status() == 200) {
                        ok++;
                    } else {
                        assertEquals(409, r.status());
                        assertEquals("CONFLICT", r.code());
                        conflict++;
                    }
                }
                assertEquals(1, ok, "exactly one free copy wins staging");
                assertEquals(1, conflict, "the second staging gets 409 CONFLICT");
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void stagingAndExpireRaceLeavesConsistentStateWithNo500() throws Exception {
        TitleFixture book = newTitle(1);
        UUID copyId = book.copyIds().get(0);
        String barcode = barcodeOf(copyId);
        Session holder = login(newMember());
        post("/api/reservations", Map.of("titleId", book.titleId().toString()), holder.access());
        // Advance just past 48h so expireHolds considers it due right as staff stages it
        clock.advance(Duration.ofHours(48).plusSeconds(1));
        librarian = staffLogin(librarianAccount);

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Res> stage = pool.submit(() -> {
                start.await();
                return post("/api/desk/holds-shelf", Map.of("code", barcode), librarian.access());
            });
            Future<Integer> expire = pool.submit(() -> {
                start.await();
                return reservationService.expireHolds();
            });
            start.countDown();
            Res sr = stage.get();
            expire.get();
            assertTrue(sr.status() == 200 || sr.status() == 409, "must be 200 or 409, got " + sr.status());
            // State check: never more than 1 READY row on this copy
            long readyCount = jdbc.sql("select count(*) from reservation where held_copy_id = :c and status = 'READY'")
                    .param("c", copyId).query(Long.class).single();
            assertTrue(readyCount <= 1);
            // If expired after staging, copy shows up in to-clear; never left stuck with READY=0 and missing from to-clear
            if (readyCount == 0) {
                boolean onShelf = jdbc.sql("select holds_shelf_at is not null from copy where id = :c")
                        .param("c", copyId).query(Boolean.class).single();
                if (onShelf) {
                    assertTrue(get("/api/desk/holds/to-clear", librarian.access()).body().toString().contains(copyId.toString()));
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // --- POST /api/desk/returns with tagId or barcode ---

    @Test
    void deskReturnsAcceptsExactlyOneOfTagIdOrBarcode() throws Exception {
        TitleFixture book = newTitle(1);
        UUID copyId = book.copyIds().get(0);
        String tag = book.tagIds().get(0);
        String barcode = barcodeOf(copyId);
        Session reader = login(newMember());

        assertEquals(201, post("/api/loans", Map.of("tagId", tag), reader.access()).status());
        assertEquals(400, post("/api/desk/returns", Map.of("tagId", tag, "barcode", barcode), librarian.access()).status());
        assertEquals(400, post("/api/desk/returns", Map.of(), librarian.access()).status());
        assertEquals(400, post("/api/desk/returns", Map.of("barcode", "  "), librarian.access()).status());
        assertEquals(404, post("/api/desk/returns", Map.of("barcode", "MISSING-BC"), librarian.access()).status());

        Res ok = post("/api/desk/returns", Map.of("barcode", " " + barcode + " "), librarian.access());
        assertEquals(200, ok.status());
        assertFalse(ok.body().get("loan").get("returnedAt").isNull());
    }

    // --- POST /api/me/returns kiosk-only (amr contains pin) ---

    @Test
    void memberReturnsRequiresCardPinKioskSession() throws Exception {
        Account member = newMember();
        Session pwd = login(member);
        MemberCard card = issueCard(member);
        Session plainCard = plainCardLogin(card);
        Session pinKiosk = pinLogin(card);
        TitleFixture book = newTitle(1);
        String tag = book.tagIds().get(0);

        assertEquals(201, post("/api/loans", Map.of("tagId", tag), pwd.access()).status());

        Res fromPwd = post("/api/me/returns", Map.of("tagId", tag), pwd.access());
        assertEquals(403, fromPwd.status());
        assertEquals("STEP_UP_REQUIRED", fromPwd.code());

        Res fromPlainCard = post("/api/me/returns", Map.of("tagId", tag), plainCard.access());
        assertEquals(403, fromPlainCard.status());
        assertEquals("STEP_UP_REQUIRED", fromPlainCard.code());

        Res fromKiosk = post("/api/me/returns", Map.of("tagId", tag), pinKiosk.access());
        assertEquals(200, fromKiosk.status());
        assertFalse(fromKiosk.body().get("loan").get("returnedAt").isNull());
    }

    @Test
    void kioskReturnWorksWithMustChangePasswordOnlyWithPin() throws Exception {
        Account member = newMember(true, Member.Status.ACTIVE);
        MemberCard card = issueCard(member);
        Session pinKiosk = pinLogin(card);
        Session plainCard = plainCardLogin(card);
        TitleFixture book = newTitle(1);
        String tag = book.tagIds().get(0);

        assertEquals(201, post("/api/loans", Map.of("tagId", tag), pinKiosk.access()).status());
        Res blockedPlain = post("/api/me/returns", Map.of("tagId", tag), plainCard.access());
        assertEquals(403, blockedPlain.status());
        assertEquals("PASSWORD_CHANGE_REQUIRED", blockedPlain.code());

        assertEquals(200, post("/api/me/returns", Map.of("tagId", tag), pinKiosk.access()).status());
    }

    // --- POST /api/titles/{titleId}/copies optional barcode ---

    @Test
    void createCopyGeneratesUniqueStBarcodeSkippingTakenOnes() throws Exception {
        UUID titleId = newTitle(0).titleId();
        // Pre-occupy ST-000001 and ST-000002 to prove sequence skips taken manual barcodes without aborting tx.
        jdbc.sql("insert into copy (id, title_id, barcode, status) values (:id, :t, 'ST-000001', 'LENDABLE') on conflict do nothing")
                .param("id", UUID.randomUUID()).param("t", titleId).update();
        jdbc.sql("insert into copy (id, title_id, barcode, status) values (:id, :t, 'ST-000002', 'LENDABLE') on conflict do nothing")
                .param("id", UUID.randomUUID()).param("t", titleId).update();

        Res omitted = post("/api/titles/" + titleId + "/copies", Map.of(), librarian.access());
        assertEquals(201, omitted.status());
        String bc1 = omitted.body().get("barcode").asString();
        assertTrue(bc1.matches("ST-\\d{6,}"), "got " + bc1);

        Map<String, Object> blankBody = new HashMap<>();
        blankBody.put("barcode", "   ");
        Res blank = post("/api/titles/" + titleId + "/copies", blankBody, librarian.access());
        assertEquals(201, blank.status());
        String bc2 = blank.body().get("barcode").asString();
        assertTrue(bc2.matches("ST-\\d{6,}"));
        assertFalse(bc1.equals(bc2));

        // Concurrent auto-barcodes all succeed uniquely
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Res>> fs = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                fs.add(pool.submit(() -> {
                    start.await();
                    return post("/api/titles/" + titleId + "/copies", Map.of(), librarian.access());
                }));
            }
            start.countDown();
            Set<String> seen = new HashSet<>();
            for (Future<Res> f : fs) {
                Res r = f.get();
                assertEquals(201, r.status(), r.body().toString());
                assertTrue(seen.add(r.body().get("barcode").asString()));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // --- PUT /api/copies/{copyId}/tag ---

    @Test
    void enrolTagEnforcesUniquenessReplaceAndOnLoan() throws Exception {
        TitleFixture book = newTitle(0);
        UUID c1 = UUID.fromString(post("/api/titles/" + book.titleId() + "/copies", Map.of(), librarian.access())
                .body().get("copyId").asString());
        UUID c2 = UUID.fromString(post("/api/titles/" + book.titleId() + "/copies", Map.of(), librarian.access())
                .body().get("copyId").asString());
        String tag1 = "04" + randomHex(6);
        String tag2 = randomHex(8);
        String tag3 = randomHex(8);

        // First enrol
        Res enrolled = put("/api/copies/" + c1 + "/tag", Map.of("tagId", tag1), librarian.access());
        assertEquals(200, enrolled.status());
        assertEquals(tag1, enrolled.body().get("tagId").asString());
        assertEquals(1L, jdbc.sql("select count(*) from audit_log where action = 'COPY_TAG' and target = :c")
                .param("c", c1.toString()).query(Long.class).single());

        // Same tag again -> 200
        assertEquals(200, put("/api/copies/" + c1 + "/tag", Map.of("tagId", tag1), librarian.access()).status());

        // Tag on another copy -> 409 CONFLICT
        assertEquals(409, put("/api/copies/" + c2 + "/tag", Map.of("tagId", tag1), librarian.access()).status());

        // Different tag without replace=true -> 409 CONFLICT
        assertEquals(409, put("/api/copies/" + c1 + "/tag", Map.of("tagId", tag2), librarian.access()).status());
        assertEquals(409, put("/api/copies/" + c1 + "/tag", Map.of("tagId", tag2, "replace", false), librarian.access()).status());

        // Different tag with replace=true -> 200
        Res replaced = put("/api/copies/" + c1 + "/tag", Map.of("tagId", tag2, "replace", true), librarian.access());
        assertEquals(200, replaced.status());
        assertEquals(tag2, replaced.body().get("tagId").asString());

        // On loan -> cannot change tag (even with replace=true), same tag still 200
        assertEquals(201, post("/api/loans", Map.of("tagId", tag2), login(newMember()).access()).status());
        assertEquals(409, put("/api/copies/" + c1 + "/tag", Map.of("tagId", tag3, "replace", true), librarian.access()).status());
        assertEquals(200, put("/api/copies/" + c1 + "/tag", Map.of("tagId", tag2), librarian.access()).status());

        // Bad format, unknown copy, unauthorized
        assertEquals(400, put("/api/copies/" + c2 + "/tag", Map.of("tagId", "bad"), librarian.access()).status());
        assertEquals(404, put("/api/copies/" + UUID.randomUUID() + "/tag", Map.of("tagId", tag3), librarian.access()).status());
        assertEquals(403, put("/api/copies/" + c2 + "/tag", Map.of("tagId", tag3), login(newMember()).access()).status());
    }
}
