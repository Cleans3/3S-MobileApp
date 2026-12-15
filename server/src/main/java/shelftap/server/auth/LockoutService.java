package shelftap.server.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.security.Hashing;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Account lockout: N failed logins inside the window lock the login name, known or not, so a locked
 * account and an unknown one answer alike. Call from a transaction that commits despite the ApiException.
 *
 * Two counters per failure. The first is keyed by account and client address: 5 failures lock that account for that address only, so
 * one person guessing from one place cannot lock the real user out from everywhere else (the old key was the account alone: anybody
 * could lock the admin out forever). The second is the account alone with a high ceiling (50 by default), so a distributed
 * guess still stops.
 */
@Service
public class LockoutService {
    private final LoginAttemptRepository attempts;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final int max;
    private final int maxPerAccount;
    private final Duration window;

    LockoutService(LoginAttemptRepository attempts, JdbcClient jdbc, Clock clock, ShelfTapProperties props) {
        this.attempts = attempts;
        this.jdbc = jdbc;
        this.clock = clock;
        this.max = props.auth().maxFailedLogins();
        this.maxPerAccount = props.auth().maxFailedLoginsPerAccount();
        this.window = props.auth().lockoutWindow();
    }

    /** Throws ACCOUNT_LOCKED when the key has used up its attempts. Keys are namespaced ("m:" member, "s:" staff). */
    public void assertNotLocked(String key) {
        String account = Hashing.sha256Hex(key.toLowerCase());
        String perAddress = perAddress(key);
        // Per-key advisory lock: parallel guesses queue up here, so they cannot all pass the count before one is recorded.
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:k))").param("k", account).query((rs, n) -> 1).list();
        Instant now = clock.instant();
        Instant since = now.minus(window);
        Instant oldest = null;
        if (attempts.countByKeyHashAndAtAfter(perAddress, since) >= max) {
            oldest = attempts.findFirstByKeyHashAndAtAfterOrderByAtAsc(perAddress, since).orElseThrow().at;
        } else if (attempts.countByKeyHashAndAtAfter(account, since) >= maxPerAccount) {
            oldest = attempts.findFirstByKeyHashAndAtAfterOrderByAtAsc(account, since).orElseThrow().at;
        }
        if (oldest != null) {
            int retryAfter = (int) Math.max(1, Duration.between(now, oldest.plus(window)).toSeconds());
            throw new ApiException(ErrorCode.ACCOUNT_LOCKED, "too many failed logins, try again later", retryAfter);
        }
    }

    public void recordFailure(String key) {
        save(Hashing.sha256Hex(key.toLowerCase()));
        save(perAddress(key));
    }

    public void clear(String key) {
        attempts.clear(Hashing.sha256Hex(key.toLowerCase()));
        attempts.clear(perAddress(key));
    }

    private void save(String hash) {
        LoginAttempt attempt = new LoginAttempt();
        attempt.keyHash = hash;
        attempt.at = clock.instant();
        attempts.save(attempt);
    }

    private static String perAddress(String key) {
        return Hashing.sha256Hex(key.toLowerCase() + "|" + clientAddress());
    }

    /** The address Tomcat resolved (X-Forwarded-For only from the trusted proxy, application.yml); "-" outside a request. */
    private static String clientAddress() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            HttpServletRequest request = servlet.getRequest();
            return request.getRemoteAddr();
        }
        return "-";
    }
}
