package shelftap.server.account;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.security.Hashing;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/**
 * The 6-digit email codes (registration, password change, recovery). Only an HMAC-SHA-256 of {@code purpose|email|code} is stored, keyed
 * with a key derived from the PII key. A code lives 10 minutes, five wrong tries burn it, a newer code for the same purpose and email
 * replaces it, and sends are throttled per purpose and email: one per 60 s, five per hour.
 */
@Service
public class EmailCodes {
    public enum Purpose { REGISTER, PASSWORD_CHANGE, RECOVERY }

    /** `CodeSent` of API.md. */
    public record CodeSent(int resendAfter, int expiresIn) {
    }

    static final Duration TTL = Duration.ofMinutes(10);
    static final Duration RESEND = Duration.ofSeconds(60);
    static final Duration HOUR = Duration.ofHours(1);
    static final int PER_HOUR = 5;
    static final int MAX_ATTEMPTS = 5;
    static final CodeSent SENT = new CodeSent((int) RESEND.toSeconds(), (int) TTL.toSeconds());

    private final SecureRandom random = new SecureRandom();
    private final JdbcClient jdbc;
    private final Clock clock;
    private final SecretKeySpec key;

    EmailCodes(JdbcClient jdbc, Clock clock, ShelfTapProperties props) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.key = new SecretKeySpec(hmac(new SecretKeySpec(props.pii().keyBytes(), "HmacSHA256"), "shelftap email code v1".getBytes(StandardCharsets.US_ASCII)),
                "HmacSHA256");
    }

    public static String normalise(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    public CodeSent sent() {
        return SENT;
    }

    /** Throttles, then stores a fresh code (replacing the previous one) and returns it for the mail. Joins the caller's transaction. */
    @Transactional
    public String issue(Purpose purpose, String email) {
        String e = normalise(email);
        throttle(purpose, e);
        String code = String.format("%06d", random.nextInt(1_000_000));
        jdbc.sql("""
                        insert into email_code (purpose, email, code_hash, expires_at, attempts, created_at) values (:p, :e, :h, :x, 0, :n)
                        on conflict (purpose, email) do update set code_hash = excluded.code_hash, expires_at = excluded.expires_at,
                            attempts = 0, created_at = excluded.created_at""")
                .param("p", purpose.name()).param("e", e).param("h", hash(purpose, e, code))
                .param("x", at(clock.instant().plus(TTL))).param("n", at(clock.instant())).update();
        return code;
    }

    /** One send per 60 s and five per hour for this purpose and email: 429 with the seconds to wait. Records the send. */
    @Transactional
    public void throttle(Purpose purpose, String email) {
        String e = normalise(email);
        Instant now = clock.instant();
        // One send at a time per key, so two parallel requests cannot both pass the count.
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:k))").param("k", "email-code:" + purpose + ":" + e).query((rs, n) -> 1).list();
        jdbc.sql("delete from email_code_send where purpose = :p and email = :e and at <= :old")
                .param("p", purpose.name()).param("e", e).param("old", at(now.minus(HOUR))).update();
        var times = jdbc.sql("select at from email_code_send where purpose = :p and email = :e order by at")
                .param("p", purpose.name()).param("e", e).query((rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant()).list();
        if (!times.isEmpty()) {
            Instant last = times.get(times.size() - 1);
            if (last.plus(RESEND).isAfter(now)) {
                throw tooMany(Duration.between(now, last.plus(RESEND)));
            }
            if (times.size() >= PER_HOUR) {
                throw tooMany(Duration.between(now, times.get(0).plus(HOUR)));
            }
        }
        jdbc.sql("insert into email_code_send (purpose, email, at) values (:p, :e, :n)")
                .param("p", purpose.name()).param("e", e).param("n", at(now)).update();
    }

    /**
     * Compares {@code code} without using it up. A wrong code counts, in its own transaction, so the count survives the exception; the
     * fifth wrong try deletes the code. Unknown, expired and burned codes are all {@code CODE_EXPIRED}.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
    public void check(Purpose purpose, String email, String code) {
        String e = normalise(email);
        Instant now = clock.instant();
        var row = jdbc.sql("select code_hash, expires_at, attempts from email_code where purpose = :p and email = :e for update")
                .param("p", purpose.name()).param("e", e)
                .query((rs, n) -> new Object[]{rs.getString(1), rs.getObject(2, OffsetDateTime.class).toInstant(), rs.getInt(3)}).optional();
        if (row.isEmpty()) {
            throw new ApiException(ErrorCode.CODE_EXPIRED, "the code expired; ask for a new one");
        }
        if (!now.isBefore((Instant) row.get()[1])) {
            burn(purpose, e);
            throw new ApiException(ErrorCode.CODE_EXPIRED, "the code expired; ask for a new one");
        }
        if (Hashing.constantTimeEquals(hash(purpose, e, code), (String) row.get()[0])) {
            return;
        }
        int attempts = (Integer) row.get()[2] + 1;
        if (attempts >= MAX_ATTEMPTS) {
            burn(purpose, e);
        } else {
            jdbc.sql("update email_code set attempts = :a where purpose = :p and email = :e")
                    .param("a", attempts).param("p", purpose.name()).param("e", e).update();
        }
        throw new ApiException(ErrorCode.CODE_INVALID, "the code is wrong", null, Map.of("attemptsLeft", MAX_ATTEMPTS - attempts));
    }

    /** Uses the code up after the action it guards succeeded. A code that vanished meanwhile (a parallel use) is {@code CODE_EXPIRED}. */
    @Transactional
    public void consume(Purpose purpose, String email) {
        if (burn(purpose, normalise(email)) == 0) {
            throw new ApiException(ErrorCode.CODE_EXPIRED, "the code expired; ask for a new one");
        }
    }

    private int burn(Purpose purpose, String e) {
        return jdbc.sql("delete from email_code where purpose = :p and email = :e").param("p", purpose.name()).param("e", e).update();
    }

    private String hash(Purpose purpose, String email, String code) {
        return HexFormat.of().formatHex(hmac(key, (purpose + "|" + email + "|" + code).getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] hmac(SecretKeySpec key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA-256 unavailable", ex);
        }
    }

    private static ApiException tooMany(Duration wait) {
        return new ApiException(ErrorCode.RATE_LIMITED, "too many codes requested; wait before asking again", (int) Math.max(1, wait.toSeconds()));
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
