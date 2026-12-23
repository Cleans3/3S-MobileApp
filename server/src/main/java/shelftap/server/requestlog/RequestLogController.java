package shelftap.server.requestlog;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.audit.AuditService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The admin's view of the request log (API.md "Request log"), newest first, cursor by id. */
@RestController
class RequestLogController {
    record Row(long id, Instant at, String method, String route, int status, String errorCode, int durationMs, String actorType,
               UUID actorId, String actorName, String deviceId, String deviceName, String ip) {
    }

    record Rows(List<Row> items, Long nextBefore) {
    }

    private static final int MAX_LIMIT = 200;

    private final JdbcClient jdbc;
    private final RequestLogStore store;
    private final AuditService audit;

    RequestLogController(JdbcClient jdbc, RequestLogStore store, AuditService audit) {
        this.jdbc = jdbc;
        this.store = store;
        this.audit = audit;
    }

    @GetMapping("/api/admin/request-log")
    Rows list(@RequestParam(required = false) UUID memberId, @RequestParam(required = false) UUID staffId,
              @RequestParam(required = false) String deviceId, @RequestParam(required = false) String route,
              @RequestParam(required = false) String errorCode, @RequestParam(required = false) Integer status,
              @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
              @RequestParam(required = false) Long before, @RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "limit must be 1 to " + MAX_LIMIT);
        }
        List<String> where = new ArrayList<>(List.of("true"));
        Map<String, Object> params = new HashMap<>();
        filter(where, params, "r.actor_type = 'MEMBER' and r.actor_id = :member", "member", memberId);
        filter(where, params, "r.actor_type = 'STAFF' and r.actor_id = :staff", "staff", staffId);
        filter(where, params, "r.device_id = lower(:device)", "device", deviceId);
        filter(where, params, "strpos(lower(r.route), lower(:route)) > 0", "route", route);
        filter(where, params, "r.error_code = :error", "error", errorCode);
        filter(where, params, "r.status = :status", "status", status);
        filter(where, params, "r.at >= :from", "from", utc(from));
        filter(where, params, "r.at <= :to", "to", utc(to));
        filter(where, params, "r.id < :before", "before", before);
        params.put("limit", limit + 1); // one more than asked: it says whether there is a next page

        store.flush(); // the newest requests are still queued
        List<Row> rows = jdbc.sql("""
                        select r.*, case r.actor_type when 'MEMBER' then (select full_name from member where id = r.actor_id)
                                                      when 'STAFF' then (select username from staff where id = r.actor_id) end as actor_name
                          from request_log r where """ + " " + String.join(" and ", where) + " order by r.id desc limit :limit")
                .params(params)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getObject("at", OffsetDateTime.class).toInstant(), rs.getString("method"),
                        rs.getString("route"), rs.getInt("status"), rs.getString("error_code"), rs.getInt("duration_ms"),
                        rs.getString("actor_type"), rs.getObject("actor_id", UUID.class), rs.getString("actor_name"),
                        rs.getString("device_id"), rs.getString("device_name"), rs.getString("ip")))
                .list();
        audit.log("REQUEST_LOG_VIEW", null, "OK");
        boolean more = rows.size() > limit;
        List<Row> items = more ? rows.subList(0, limit) : rows;
        return new Rows(items, more ? items.getLast().id() : null);
    }

    /** An absent or blank filter is no filter. */
    private static void filter(List<String> where, Map<String, Object> params, String sql, String name, Object value) {
        if (value != null && !value.toString().isBlank()) {
            where.add(sql);
            params.put(name, value);
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
