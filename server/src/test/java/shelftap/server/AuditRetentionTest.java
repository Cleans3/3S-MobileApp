package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.loan.Retention;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the audit log keeps about a member's reading, and for how long (API.md, `PUT /api/me/privacy` and the retention period). */
class AuditRetentionTest extends IntegrationTest {
    @Autowired
    Retention retention;

    long rowsWithActor(UUID member, String action) {
        return jdbc.sql("select count(*) from audit_log where actor_id = :m and action = :a").param("m", member.toString()).param("a", action).query(Long.class).single();
    }

    /** A row as the app would have written it, dated `daysAgo` real days back (the trigger's 30-day floor uses the database clock). */
    UUID insertAudit(String action, String actor, String target, String outcome, int daysAgo) {
        jdbc.sql("insert into audit_log (at, actor_type, actor_id, action, target, outcome, ip, device_id, integrity) "
                        + "values (:at, 'MEMBER', :actor, :action, :target, :outcome, '203.0.113.7', :device, 'ok')")
                .param("at", OffsetDateTime.ofInstant(Instant.now().minus(Duration.ofDays(daysAgo)), ZoneOffset.UTC))
                .param("actor", actor).param("action", action).param("target", target).param("outcome", outcome).param("device", UUID.randomUUID().toString()).update();
        return null;
    }

    @Test
    void historyOffAlsoClearsTheRefusedAttemptsAndTheReservationRowsOfTheMember() throws Exception {
        Account account = newMember();
        Session member = login(account);
        Account other = newMember();
        Session otherSession = login(other);
        TitleFixture lent = newTitle(1);
        TitleFixture free = newTitle(1);
        // a refused attempt (the copy is on loan to someone else) and a reservation, for both members
        post("/api/loans", Map.of("tagId", lent.tagIds().get(0)), otherSession.access());
        assertEquals("COPY_NOT_AVAILABLE", post("/api/loans", Map.of("tagId", lent.tagIds().get(0)), member.access()).code());
        post("/api/reservations", Map.of("titleId", free.titleId().toString()), member.access());
        post("/api/reservations", Map.of("titleId", free.titleId().toString()), otherSession.access());
        assertTrue(rowsWithActor(account.id(), "LOAN_OUT") >= 1);
        assertEquals(1, rowsWithActor(account.id(), "RESERVE"));

        assertEquals(200, put("/api/me/privacy", Map.of("historyEnabled", false), member.access()).status());

        assertEquals(0, rowsWithActor(account.id(), "LOAN_OUT"), "the refused attempt no longer says who tried");
        assertEquals(0, rowsWithActor(account.id(), "RESERVE"));
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'LOAN_OUT' and target = :t and outcome like 'DENIED%' and actor_id is null and ip is null")
                .param("t", lent.tagIds().get(0)).query(Long.class).single(), "the event stays");
        assertEquals(1, rowsWithActor(other.id(), "RESERVE"), "another member's rows are untouched");
        assertEquals(1, rowsWithActor(account.id(), "PRIVACY_CHANGE"), "the privacy change itself is not reading history and is kept");
    }

    @Test
    void afterTheRetentionPeriodEveryRowLosesWhoAndWhereAndAMemberIdTarget() throws Exception {
        UUID member = UUID.randomUUID();
        insertAudit("LOGIN", member.toString(), member.toString(), "OK", 400);
        insertAudit("REFRESH", member.toString(), UUID.randomUUID().toString(), "OK", 400);
        insertAudit("CARD_AUTH", null, "0123456789ABCDEF", "BAD_SIGNATURE", 400);
        insertAudit("CCCD_AUTH", null, "********4321", "NOT_REGISTERED", 400);
        insertAudit("LOGIN", member.toString(), member.toString(), "OK", 5); // recent

        int cleared = retention.scrubAuditOlderThan(Instant.now().minus(Duration.ofDays(365)));
        assertTrue(cleared >= 3);

        assertEquals(0, jdbc.sql("select count(*) from audit_log where at < now() - interval '300 days' and actor_id = :m").param("m", member.toString()).query(Long.class).single());
        assertEquals(0, jdbc.sql("select count(*) from audit_log where at < now() - interval '300 days' and target = :m").param("m", member.toString()).query(Long.class).single(),
                "a member-id target of an old login is cleared");
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'CARD_AUTH' and target = '0123456789ABCDEF' and outcome = 'BAD_SIGNATURE' and ip is null").query(Long.class).single(),
                "the event, and a card id that is not a member id, stay");
        assertEquals(0, jdbc.sql("select count(*) from audit_log where at < now() - interval '300 days' and target = '********4321'").query(Long.class).single(),
                "the masked national ID of an old chip login is cleared");
        assertEquals(1, jdbc.sql("select count(*) from audit_log where at > now() - interval '30 days' and actor_id = :m and action = 'LOGIN'").param("m", member.toString()).query(Long.class).single(),
                "a recent row keeps its actor");
    }

    @Test
    void theDatabaseRefusesToClearARecentSecurityRowOrToChangeAnythingElse() throws Exception {
        UUID member = UUID.randomUUID();
        insertAudit("LOGIN", member.toString(), member.toString(), "OK", 1);
        insertAudit("LOGIN", member.toString(), member.toString(), "OK", 400);

        assertThrows(DataAccessException.class, () -> jdbc.sql("update audit_log set actor_id = null, ip = null, device_id = null where action = 'LOGIN' and actor_id = :m and at > now() - interval '30 days'")
                .param("m", member.toString()).update(), "a young login row cannot be cleared");
        assertThrows(DataAccessException.class, () -> jdbc.sql("update audit_log set outcome = 'FAILED', actor_id = null, ip = null, device_id = null where action = 'LOGIN' and actor_id = :m")
                .param("m", member.toString()).update(), "the event cannot change");
        assertThrows(DataAccessException.class, () -> jdbc.sql("update audit_log set actor_id = 'x' where action = 'LOGIN' and actor_id = :m")
                .param("m", member.toString()).update(), "who cannot be rewritten");
        assertThrows(DataAccessException.class, () -> jdbc.sql("delete from audit_log where actor_id = :m").param("m", member.toString()).update());
    }

    @Test
    void theRetentionPeriodHasAFloorOfThirtyDays() {
        assertThrows(IllegalStateException.class, () -> new ShelfTapProperties.Privacy(Duration.ofDays(365), Duration.ofDays(29)));
        assertEquals(Duration.ofDays(365), new ShelfTapProperties.Privacy(Duration.ofDays(365), Duration.ofDays(365)).auditRetention());
    }
}
