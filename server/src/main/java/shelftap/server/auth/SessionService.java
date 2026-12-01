package shelftap.server.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * The member's own signed-in sessions: one per login, found through the live refresh token of each family. Ending one
 * revokes its family, and the request filter then refuses its access token at once.
 */
@Service
public class SessionService {
    public record SessionItem(UUID sessionId, String deviceName, String method, Instant createdAt, Instant lastUsedAt, boolean current) {
    }

    private final JdbcClient jdbc;
    private final RefreshTokenRepository refreshTokens;
    private final AuditService audit;
    private final Clock clock;

    SessionService(JdbcClient jdbc, RefreshTokenRepository refreshTokens, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
        this.clock = clock;
    }

    /** The live (unused, unrevoked, unexpired) token of each family, newest use first. */
    public List<SessionItem> list(UUID memberId, UUID currentFamily) {
        return jdbc.sql("""
                        select family_id, device_name, method, family_started_at, issued_at from refresh_token
                        where subject_type = 'MEMBER' and subject_id = :member and used_at is null and revoked_at is null and expires_at > :now
                        order by issued_at desc""")
                .param("member", memberId).param("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .query((rs, n) -> new SessionItem(rs.getObject("family_id", UUID.class), rs.getString("device_name"), rs.getString("method"),
                        rs.getObject("family_started_at", OffsetDateTime.class).toInstant(), rs.getObject("issued_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("family_id", UUID.class).equals(currentFamily)))
                .list();
    }

    /** Someone else's session answers NOT_FOUND, exactly like an unknown id. */
    @Transactional(noRollbackFor = ApiException.class)
    public void revoke(UUID memberId, UUID sessionId) {
        long mine = jdbc.sql("select count(*) from refresh_token where family_id = :f and subject_type = 'MEMBER' and subject_id = :m")
                .param("f", sessionId).param("m", memberId).query(Long.class).single();
        if (mine == 0) {
            audit.log("SESSION_REVOKE", sessionId.toString(), "DENIED_" + ErrorCode.NOT_FOUND);
            throw new ApiException(ErrorCode.NOT_FOUND, "session not found");
        }
        refreshTokens.revokeFamily(sessionId, clock.instant());
        audit.log("SESSION_REVOKE", sessionId.toString(), "OK");
    }

    /** "Sign out everywhere else". */
    @Transactional
    public int revokeOthers(UUID memberId, UUID currentFamily) {
        int ended = refreshTokens.revokeAllExcept(memberId, currentFamily, clock.instant());
        audit.log("SESSION_REVOKE_OTHERS", memberId.toString(), "OK_" + ended);
        return ended;
    }
}
