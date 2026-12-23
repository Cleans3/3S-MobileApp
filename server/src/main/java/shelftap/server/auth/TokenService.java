package shelftap.server.auth;

import org.springframework.stereotype.Service;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.requestlog.RequestLog;
import shelftap.server.security.Hashing;
import shelftap.server.security.JwtService;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/** Mints a session: one opaque refresh token (256 random bits, stored hashed) plus a short access JWT. */
@Service
public class TokenService {
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Whose session this is. `role` is MEMBER, LIBRARIAN or ADMIN. */
    public record Subject(RefreshToken.SubjectType type, UUID id, String role, boolean mustChangePassword) {
    }

    private final RefreshTokenRepository tokens;
    private final JwtService jwt;
    private final Clock clock;
    private final ShelfTapProperties props;
    private final SessionService sessions;

    TokenService(RefreshTokenRepository tokens, JwtService jwt, Clock clock, ShelfTapProperties props, SessionService sessions) {
        this.tokens = tokens;
        this.jwt = jwt;
        this.clock = clock;
        this.props = props;
        this.sessions = sessions;
    }

    /** A new access token for a session that already exists, with a fresh `auth_time` (the staff step-up). No refresh token changes. */
    public record Access(String accessToken, long expiresIn) {
    }

    public Access reauthenticated(Subject subject, UUID familyId, UUID deviceId, RefreshToken.Method method) {
        String access = jwt.issue(subject.id(), subject.role(), method.amr, familyId, deviceId, clock.instant());
        return new Access(access, props.jwt().accessTtl().toSeconds());
    }

    /**
     * `familyId` null starts a new family (a login); a refresh passes the family it rotates inside and the time its login
     * happened. A token never outlives the family: its expiry is the earlier of the sliding and the absolute limit.
     */
    public TokenPair issue(Subject subject, UUID deviceId, RefreshToken.Method method, String cardId, UUID familyId,
                           Instant familyStartedAt, String deviceName) {
        Instant now = clock.instant();
        Instant started = familyId != null && familyStartedAt != null ? familyStartedAt : now;
        if (familyId == null && subject.type() == RefreshToken.SubjectType.MEMBER) {
            sessions.makeRoomFor(subject.id()); // a login, not a rotation: keep the member within the session limit
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);

        RefreshToken row = new RefreshToken();
        row.familyId = familyId != null ? familyId : UUID.randomUUID();
        row.subjectType = subject.type();
        row.subjectId = subject.id();
        row.tokenHash = Hashing.sha256Hex(refresh);
        row.deviceId = deviceId;
        row.deviceName = DeviceNames.clean(deviceName);
        row.method = method;
        row.cardId = cardId;
        row.issuedAt = now;
        row.familyStartedAt = started;
        // Staff sessions are short: 12 h idle, 24 h absolute. Members keep the long sliding window.
        boolean staff = subject.type() == RefreshToken.SubjectType.STAFF;
        Instant sliding = now.plus(staff ? props.auth().staffRefreshIdle() : props.jwt().refreshTtl());
        Instant absolute = started.plus(staff ? props.auth().staffRefreshAbsolute() : props.jwt().refreshAbsoluteTtl());
        row.expiresAt = sliding.isBefore(absolute) ? sliding : absolute;
        tokens.save(row);

        String access = jwt.issue(subject.id(), subject.role(), method.amr, row.familyId, deviceId, started);
        RequestLog.signedIn(subject.type().name(), subject.id(), deviceId, row.familyId);
        return new TokenPair(access, props.jwt().accessTtl().toSeconds(), refresh, subject.mustChangePassword(), null);
    }
}
