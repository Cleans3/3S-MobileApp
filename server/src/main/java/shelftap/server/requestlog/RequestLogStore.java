package shelftap.server.requestlog;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Writes the request log in batches off the request thread. The queue is bounded: under a flood rows are dropped (and counted in
 * the server log) rather than slowing requests or filling the memory. The audit log, not this one, is the record of actions.
 */
@Component
public class RequestLogStore {
    /** `METHOD route` of the requests that are a member's reading: unidentified when history is off (see Retention). */
    public static final Set<String> READING = Set.of("POST /api/loans", "POST /api/loans/{loanId}/renew", "POST /api/me/returns",
            "POST /api/reservations", "DELETE /api/reservations/{reservationId}",
            "POST /api/me/loans/{loanId}/report", "DELETE /api/me/loans/{loanId}/report");

    record Entry(Instant at, String method, String route, int status, String errorCode, int durationMs, String actorType,
                 UUID actorId, String deviceId, UUID familyId, String ip) {
    }

    /** A reading request of a member who keeps no history (or no longer exists) is stored without who and where. */
    private static final String INSERT = """
            insert into request_log (at, method, route, status, error_code, duration_ms, actor_type, actor_id, device_id, device_name, ip)
            select ?, ?, ?, ?, ?, ?, ?,
                   case when x.hide then null else ?::uuid end,
                   case when x.hide then null else ? end,
                   case when x.hide then null else
                        (select device_name from refresh_token where family_id = ?::uuid and device_name is not null limit 1) end,
                   case when x.hide then null else ? end
              from (select ?::boolean and not exists (select 1 from member where id = ?::uuid and history_enabled) as hide) x""";

    private static final Logger log = LoggerFactory.getLogger(RequestLogStore.class);
    private static final int CAPACITY = 10_000;

    private final BlockingQueue<Entry> queue = new ArrayBlockingQueue<>(CAPACITY);
    private final AtomicLong dropped = new AtomicLong();
    private final JdbcTemplate jdbc;

    RequestLogStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void add(Entry entry) {
        if (!queue.offer(entry)) {
            dropped.incrementAndGet();
        }
    }

    @PreDestroy
    @Scheduled(fixedDelayString = "PT1S")
    synchronized void flush() {
        long lost = dropped.getAndSet(0);
        if (lost > 0) {
            log.warn("request log queue was full: {} rows dropped", lost);
        }
        List<Entry> batch = new ArrayList<>();
        queue.drainTo(batch);
        if (batch.isEmpty()) {
            return;
        }
        try {
            jdbc.batchUpdate(INSERT, batch, batch.size(), (statement, e) -> {
                boolean reading = "MEMBER".equals(e.actorType()) && READING.contains(e.method() + " " + e.route());
                Object[] values = {OffsetDateTime.ofInstant(e.at(), ZoneOffset.UTC), e.method(), e.route(), e.status(), e.errorCode(),
                        e.durationMs(), e.actorType(), e.actorId(), e.deviceId(), e.familyId(), e.ip(), reading, e.actorId()};
                for (int i = 0; i < values.length; i++) {
                    statement.setObject(i + 1, values[i]);
                }
            });
        } catch (RuntimeException e) {
            log.warn("request log: {} rows not written", batch.size(), e);
        }
    }
}
