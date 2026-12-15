package shelftap.server.report;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;

import java.util.List;
import java.util.Locale;

/** Staff-only (role check is in SecurityConfig). */
@RestController
@RequestMapping("/api")
class ReportController {
    private static final int MAX_SIZE = 50;

    private final ReportService reports;

    ReportController(ReportService reports) {
        this.reports = reports;
    }

    @GetMapping("/fines")
    PageDto<ReportService.FineRow> fines(@RequestParam(defaultValue = "UNPAID") String status,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "20") int size) {
        ReportService.FineStatus parsed;
        try {
            parsed = ReportService.FineStatus.valueOf(status.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "status: UNPAID, PAID or ALL");
        }
        if (page < 0 || size < 1 || (long) page * Math.min(size, MAX_SIZE) > Integer.MAX_VALUE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "page or size out of range");
        }
        return reports.fines(parsed, page, Math.min(size, MAX_SIZE));
    }

    @GetMapping("/reports/overdue")
    List<ReportService.OverdueRow> overdue() {
        return reports.overdue();
    }

    @GetMapping("/reports/popular")
    List<ReportService.PopularRow> popular(@RequestParam(defaultValue = "30") int days, @RequestParam(defaultValue = "10") int limit) {
        range(days, limit);
        return reports.popular(days, limit);
    }

    @GetMapping("/reports/active-members")
    List<ReportService.ActiveRow> activeMembers(@RequestParam(defaultValue = "30") int days, @RequestParam(defaultValue = "20") int limit) {
        range(days, limit);
        return reports.activeMembers(days, limit);
    }

    @GetMapping("/policy")
    ReportService.Policy policy() {
        return reports.policy();
    }

    private static void range(int days, int limit) {
        if (days < 1 || days > 365 || limit < 1 || limit > 100) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "days must be 1..365 and limit 1..100");
        }
    }
}
