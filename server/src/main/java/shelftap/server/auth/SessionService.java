package shelftap.server.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.config.ShelfTapProperties;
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
    private final int maxSessions;
    private final TrustedDevices trustedDevices;

    SessionService(JdbcClient jdbc, RefreshTokenRepository refreshTokens, AuditService audit, Clock clock, ShelfTapProperties props,
                   TrustedDevices trustedDevices) {
        this.trustedDevices = trustedDevices;
        this.jdbc = jdbc;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
        this.clock = clock;
        this.maxSessions = props.auth().maxSessions();
    }

    /** The live (unused, unrevoked, unexpired) token of each family, newest use first. */
    public List<SessionItem> list(UUID memberId, UUID currentFamily) {
        return jdbc.sql("""
                        select family_id, device_name, method, family_started_at, issued_at from refresh_token
                        where subject_type = 'MEMBER' and subject_id = :member and used_at is null and revoked_at is null and expires_at > :now
                        order by issued_at desc""")
                .param("member", memberId).param("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .query((rs, n) -> new SessionItem(rs.getObject("family_id", UUID.class), rs.getString("device_name"), "CARD_PIN".equals(rs.getString("method")) ? "CARD" : rs.getString("method"),
                        rs.getObject("family_started_at", OffsetDateTime.class).toInstant(), rs.getObject("issued_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("family_id", UUID.class).equals(currentFamily)))
                .list();
    }

    /** The label the phone of this session gave itself (null when it gave none). */
    public String deviceNameOf(UUID familyId) {
        return jdbc.sql("select device_name from refresh_token where family_id = :f order by issued_at desc limit 1")
                .param("f", familyId).query(String.class).optional().orElse(null);
    }

    /** Staff view of a member's sessions. */
    public List<SessionItem> listFor(UUID memberId) {
        requireMember(memberId);
        return list(memberId, null);
    }

    /** Staff ends every session of a member. The audit row names the staff account (from the token) and the member. */
    @Transactional(noRollbackFor = ApiException.class)
    public int revokeAllFor(UUID memberId) {
        requireMember(memberId);
        int ended = refreshTokens.revokeAllExcept(memberId, new UUID(0, 0), clock.instant());
        trustedDevices.forgetAllBut(memberId, null);
        audit.log("SESSION_REVOKE_STAFF", memberId.toString(), "OK_" + ended);
        return ended;
    }

    /** Ends every session of a staff account (deactivated, demoted or given a new password by an admin); the caller writes the audit row. */
    @Transactional
    public int revokeAllForStaff(UUID staffId) {
        return refreshTokens.revokeAllExcept(staffId, new UUID(0, 0), clock.instant());
    }

    /**
     * Called before a new member session is created: if the member already has [maxSessions] live ones, the least recently used
     * are ended so that, with the new one, the limit holds.
     */
    @Transactional
    public void makeRoomFor(UUID memberId) {
        List<UUID> live = jdbc.sql("""
                        select family_id from refresh_token
                        where subject_type = 'MEMBER' and subject_id = :member and used_at is null and revoked_at is null and expires_at > :now
                        order by issued_at desc, id desc""")
                .param("member", memberId).param("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .query((rs, n) -> rs.getObject("family_id", UUID.class)).list();
        for (int i = Math.max(0, maxSessions - 1); i < live.size(); i++) {
            refreshTokens.revokeFamily(live.get(i), clock.instant());
            audit.log("SESSION_REVOKE", live.get(i).toString(), "EVICTED_LIMIT");
        }
    }

    private void requireMember(UUID memberId) {
        if (jdbc.sql("select count(*) from member where id = :id").param("id", memberId).query(Long.class).single() == 0) {
            audit.log("SESSION_REVOKE_STAFF", memberId.toString(), "DENIED_" + ErrorCode.NOT_FOUND);
            throw new ApiException(ErrorCode.NOT_FOUND, "member not found");
        }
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
        trustedDevices.forgetDeviceOf(memberId, sessionId);
        audit.log("SESSION_REVOKE", sessionId.toString(), "OK");
    }

    /** "Sign out everywhere else". */
    @Transactional
    public int revokeOthers(UUID memberId, UUID currentFamily) {
        int ended = refreshTokens.revokeAllExcept(memberId, currentFamily, clock.instant());
        trustedDevices.forgetAllBut(memberId, currentFamily);
        audit.log("SESSION_REVOKE_OTHERS", memberId.toString(), "OK_" + ended);
        return ended;
    }
}
