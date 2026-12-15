package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A retried self-checkout is safe, and the member who already has the book is told so (API.md, POST /api/loans). */
class IdempotencyTest extends IntegrationTest {
    Res checkout(Session who, String tag, String key) throws Exception {
        var request = MockMvcRequestBuilders.post("/api/loans").contentType("application/json").content("{\"tagId\":\"" + tag + "\"}")
                .header("Authorization", "Bearer " + who.access());
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return call(request);
    }

    long loanRows(String tag) {
        return jdbc.sql("select count(*) from loan l join copy c on c.id = l.copy_id where c.tag_id = :t").param("t", tag).query(Long.class).single();
    }

    @Test
    void aRetryWithTheSameKeyReturnsTheSameLoanAndDoesNothingElse() throws Exception {
        Session me = login(newMember());
        String tag = newTitle(1).tagIds().get(0);
        String key = UUID.randomUUID().toString();

        Res first = checkout(me, tag, key);
        Res retry = checkout(me, tag, key);

        assertEquals(201, first.status());
        assertEquals(201, retry.status(), "the lost answer is simply given again");
        assertEquals(first.body().get("loanId").asString(), retry.body().get("loanId").asString());
        assertEquals(1, loanRows(tag));
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'LOAN_OUT' and outcome = 'OK' and target = :t")
                .param("t", first.body().get("loanId").asString()).query(Long.class).single(), "one action, one audit row");
    }

    @Test
    void withoutAKeyASecondTapOfTheOwnerIsToldItIsAlreadyHis() throws Exception {
        Session me = login(newMember());
        String tag = newTitle(1).tagIds().get(0);
        assertEquals(201, checkout(me, tag, null).status());
        Res second = checkout(me, tag, null);
        assertEquals(409, second.status());
        assertEquals("ALREADY_BORROWED_BY_YOU", second.code());
        assertEquals("COPY_NOT_AVAILABLE", checkout(login(newMember()), tag, null).code(), "someone else still gets the general answer");
    }

    @Test
    void aDifferentKeyOnTheSameBookIsAlreadyBorrowedByYou() throws Exception {
        Session me = login(newMember());
        String tag = newTitle(1).tagIds().get(0);
        assertEquals(201, checkout(me, tag, "key-one").status());
        assertEquals("ALREADY_BORROWED_BY_YOU", checkout(me, tag, "key-two").code());
    }

    @Test
    void aKeyUsedForAnotherTagIsRefused() throws Exception {
        Session me = login(newMember());
        String tagA = newTitle(1).tagIds().get(0);
        String tagB = newTitle(1).tagIds().get(0);
        assertEquals(201, checkout(me, tagA, "same-key").status());
        Res wrong = checkout(me, tagB, "same-key");
        assertEquals(400, wrong.status());
        assertEquals("VALIDATION_FAILED", wrong.code());
        assertEquals(0, loanRows(tagB));
    }

    @Test
    void keysAreKeptPerMember() throws Exception {
        Session a = login(newMember());
        Session b = login(newMember());
        String tagA = newTitle(1).tagIds().get(0);
        String tagB = newTitle(1).tagIds().get(0);
        assertEquals(201, checkout(a, tagA, "shared").status());
        assertEquals(201, checkout(b, tagB, "shared").status(), "another member's key is a different key");
        assertEquals(1, loanRows(tagB));
    }

    @Test
    void badKeysAreRefused() throws Exception {
        Session me = login(newMember());
        String tag = newTitle(1).tagIds().get(0);
        assertEquals("VALIDATION_FAILED", checkout(me, tag, "has space").code());
        assertEquals("VALIDATION_FAILED", checkout(me, tag, "x".repeat(65)).code());
        assertEquals(0, loanRows(tag));
    }

    @Test
    void aRefusedAttemptStoresNoKeySoALaterRetryCanSucceed() throws Exception {
        Session holder = login(newMember());
        Session me = login(newMember());
        String tag = newTitle(1).tagIds().get(0);
        UUID loan = UUID.fromString(checkout(holder, tag, null).body().get("loanId").asString());
        assertEquals("COPY_NOT_AVAILABLE", checkout(me, tag, "retry-later").code());
        // the copy comes back, and the retry with the same key now works
        jdbc.sql("update loan set returned_at = now() where id = :id").param("id", loan).update();
        assertEquals(201, checkout(me, tag, "retry-later").status());
    }

    @Test
    void twoRequestsWithOneKeyAtOnceMakeOneLoan() throws Exception {
        for (int round = 0; round < 15; round++) {
            Session me = login(newMember());
            String tag = newTitle(1).tagIds().get(0);
            String key = "race-" + round;
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Res>> futures = new java.util.ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    Callable<Res> call = () -> {
                        go.await();
                        return checkout(me, tag, key);
                    };
                    futures.add(pool.submit(call));
                }
                go.countDown();
                Res a = futures.get(0).get();
                Res b = futures.get(1).get();
                assertEquals(201, a.status(), "round " + round);
                assertEquals(201, b.status(), "round " + round);
                assertEquals(a.body().get("loanId").asString(), b.body().get("loanId").asString(), "round " + round);
                assertEquals(1, loanRows(tag), "round " + round);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void oldKeysAreDeletedByTheMaintenanceJob() throws Exception {
        Session me = login(newMember());
        String tag = newTitle(1).tagIds().get(0);
        checkout(me, tag, "old-key");
        jdbc.sql("update idempotency_key set created_at = now() - interval '3 days' where key = 'old-key'").update();
        assertTrue(jdbc.sql("select count(*) from idempotency_key where key = 'old-key'").query(Long.class).single() == 1);
        retention.run();
        assertEquals(0, jdbc.sql("select count(*) from idempotency_key where key = 'old-key'").query(Long.class).single());
    }

    @org.springframework.beans.factory.annotation.Autowired
    shelftap.server.loan.Retention retention;
}
