package shelftap.server.audit;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Instant;
import java.util.List;

/** Role ADMIN only (SecurityConfig): the newest audit rows, so the admin can review staff and card actions. */
@RestController
@RequestMapping("/api/admin")
class AuditController {
    record AuditRow(long id, Instant at, String actorType, String actorId, String action, String target, String outcome) {
    }

    private final AuditLogRepository rows;

    AuditController(AuditLogRepository rows) {
        this.rows = rows;
    }

    @GetMapping("/audit")
    List<AuditRow> recent(@RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > 200) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "limit must be 1..200");
        }
        return rows.findAll(PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "id"))).stream()
                .map(r -> new AuditRow(r.id, r.at, r.actorType, r.actorId, r.action, r.target, r.outcome)).toList();
    }
}
