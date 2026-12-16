package shelftap.server.web;

import java.util.Map;

/** A business error that maps to one problem+json response. No stack trace: it is control flow, not a fault. */
public class ApiException extends RuntimeException {
    public final ErrorCode code;
    public final Integer retryAfterSeconds;
    /** Extra top-level fields of the problem body (`attemptsLeft`, `nextAllowedAt`), for clients that branch on them. */
    public final Map<String, Object> extra;

    public ApiException(ErrorCode code, String detail) {
        this(code, detail, null);
    }

    public ApiException(ErrorCode code, String detail, Integer retryAfterSeconds) {
        this(code, detail, retryAfterSeconds, Map.of());
    }

    public ApiException(ErrorCode code, String detail, Integer retryAfterSeconds, Map<String, Object> extra) {
        super(detail, null, false, false);
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
        this.extra = extra;
    }
}
