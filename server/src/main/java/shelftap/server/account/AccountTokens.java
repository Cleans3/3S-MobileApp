package shelftap.server.account;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import shelftap.server.security.Hashing;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * The two single-use links of the account flows: the registration token (after the email code, before the password) and the recovery
 * token (the "not you?" link of the password-changed mail). 32 random bytes, stored as SHA-256 only, one live token per email
 * (registration) or per member (recovery): a newer one replaces the older.
 */
@Component
public class AccountTokens {
    public enum Kind { REGISTRATION, RECOVERY }

    public record Row(String email, UUID memberId) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final Clock clock;

    AccountTokens(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Joins the caller's transaction. {@code memberId} is null for a registration. */
    public String issue(Kind kind, String email, UUID memberId, Duration ttl) {
        if (kind == Kind.RECOVERY) {
            jdbc.sql("delete from account_token where kind = 'RECOVERY' and member_id = :m").param("m", memberId).update();
        } else {
            jdbc.sql("delete from account_token where kind = 'REGISTRATION' and email = :e").param("e", email).update();
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        jdbc.sql("insert into account_token (token_hash, kind, email, member_id, expires_at) values (:h, :k, :e, :m, :x)")
                .param("h", Hashing.sha256Hex(token)).param("k", kind.name()).param("e", email).param("m", memberId)
                .param("x", OffsetDateTime.ofInstant(clock.instant().plus(ttl), ZoneOffset.UTC)).update();
        return token;
    }

    public Optional<Row> find(Kind kind, String token) {
        return jdbc.sql("select email, member_id from account_token where token_hash = :h and kind = :k and expires_at > :n")
                .param("h", Hashing.sha256Hex(token)).param("k", kind.name()).param("n", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .query((rs, n) -> new Row(rs.getString(1), rs.getObject(2, UUID.class))).optional();
    }

    /** Uses the token up; false when it was already gone (a parallel use) or expired. */
    public boolean consume(Kind kind, String token) {
        return jdbc.sql("delete from account_token where token_hash = :h and kind = :k and expires_at > :n")
                .param("h", Hashing.sha256Hex(token)).param("k", kind.name()).param("n", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .update() == 1;
    }
}
