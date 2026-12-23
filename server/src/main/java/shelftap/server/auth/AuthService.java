package shelftap.server.auth;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.account.AccountMails;
import shelftap.server.account.AccountTokens;
import shelftap.server.account.EmailCodes;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.audit.AuditService;
import shelftap.server.audit.AuditService.Actor;
import shelftap.server.card.Card;
import shelftap.server.card.CardRepository;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.member.Staff;
import shelftap.server.member.StaffRepository;
import shelftap.server.security.Hashing;
import shelftap.server.security.PasswordPolicy;
import shelftap.server.security.Passwords;
import shelftap.server.wallet.FeeService;
import jakarta.persistence.EntityManager;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static shelftap.server.auth.RefreshToken.Method.PWD;
import static shelftap.server.auth.RefreshToken.SubjectType.MEMBER;
import static shelftap.server.auth.RefreshToken.SubjectType.STAFF;

/**
 * Password login, staff login, refresh rotation, logout and password change.
 * Every method commits its failure bookkeeping (attempt counters, family revocation, audit rows) even when it ends in an ApiException.
 */
@Service
public class AuthService {
    private final MemberRepository members;
    private final StaffRepository staff;
    private final CardRepository cards;
    private final RefreshTokenRepository refreshTokens;
    private final TokenService tokens;
    private final LockoutService lockout;
    private final Passwords passwords;
    private final AuditService audit;
    private final Clock clock;
    private final FeeService fees;
    private final EntityManager em;
    private final TrustedDevices trustedDevices;
    private final EmailCodes codes;
    private final AccountTokens accountTokens;
    private final AccountMails mails;
    private final Duration passwordChangeInterval;

    AuthService(MemberRepository members, StaffRepository staff, CardRepository cards, RefreshTokenRepository refreshTokens,
                TokenService tokens, LockoutService lockout, Passwords passwords, AuditService audit, Clock clock,
                FeeService fees, EntityManager em, TrustedDevices trustedDevices, EmailCodes codes, AccountTokens accountTokens,
                AccountMails mails, ShelfTapProperties props) {
        this.codes = codes;
        this.accountTokens = accountTokens;
        this.mails = mails;
        this.passwordChangeInterval = props.auth().passwordChangeInterval();
        this.trustedDevices = trustedDevices;
        this.members = members;
        this.staff = staff;
        this.cards = cards;
        this.refreshTokens = refreshTokens;
        this.tokens = tokens;
        this.lockout = lockout;
        this.passwords = passwords;
        this.audit = audit;
        this.clock = clock;
        this.fees = fees;
        this.em = em;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair login(String email, String password, UUID deviceId, String deviceName) {
        String key = "m:" + normalise(email);
        lockedCheck(key, Actor.ANON, deviceId, "LOGIN");
        Optional<Member> found = members.findByEmail(email.strip());
        // Same work and same answer whether the email exists or not (no user enumeration).
        if (!passwords.matches(password, found.map(m -> m.passwordHash).orElse(null))) {
            lockout.recordFailure(key);
            audit.log(Actor.ANON, deviceId, "LOGIN", null, "FAILED");
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "invalid email or password");
        }
        Member member = found.get();
        lockout.clear(key);
        audit.log(Actor.member(member.id), deviceId, "LOGIN", member.id.toString(), "OK");
        // The password proves the member is there, like the card PIN does: collect the annual fee if it is due and covered.
        // The fee check locks and loads the row itself, so drop the copy read above (a stale balance would be written back).
        em.detach(member);
        fees.chargeIfDue(member.id);
        trustedDevices.trust(member.id, deviceId); // a later plain card tap may log in on this phone (SEC-119)
        return tokens.issue(memberSubject(member), deviceId, PWD, null, null, null, deviceName).withCccdCan(can(member));
    }

    /** The CAN of a desk-verified CCCD (its last 6 digits): the trusted phone opens the chip with it (API.md). */
    private static String can(Member member) {
        String cccd = member.cccd;
        return member.identityVerified && cccd != null && cccd.length() >= 6 ? cccd.substring(cccd.length() - 6) : null;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair staffLogin(String username, String password, UUID deviceId) {
        String key = "s:" + normalise(username);
        lockedCheck(key, Actor.ANON, deviceId, "STAFF_LOGIN");
        Optional<Staff> found = staff.findByUsername(username.strip()).filter(s -> s.active);
        if (!passwords.matches(password, found.map(s -> s.passwordHash).orElse(null))) {
            lockout.recordFailure(key);
            audit.log(Actor.ANON, deviceId, "STAFF_LOGIN", null, "FAILED");
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "invalid username or password");
        }
        Staff account = found.get();
        lockout.clear(key);
        audit.log(Actor.staff(account.id), deviceId, "STAFF_LOGIN", account.id.toString(), "OK");
        return tokens.issue(staffSubject(account), deviceId, PWD, null, null, null, null);
    }

    /**
     * The staff step-up: the password again, then a new access token of the same session with a fresh `auth_time`. A wrong password
     * is counted by the same lockout as a login, so `reauth` is no way around it.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenService.Access reauth(UUID staffId, UUID familyId, UUID deviceId, String password) {
        Staff account = staff.findById(staffId).filter(s -> s.active).orElseThrow(() -> new ApiException(ErrorCode.TOKEN_INVALID, "access token invalid"));
        String key = "s:" + normalise(account.username);
        lockedCheck(key, Actor.staff(staffId), deviceId, "STAFF_REAUTH");
        if (!passwords.matches(password, account.passwordHash)) {
            lockout.recordFailure(key);
            audit.log(Actor.staff(staffId), deviceId, "STAFF_REAUTH", staffId.toString(), "FAILED");
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "password is wrong");
        }
        lockout.clear(key);
        audit.log(Actor.staff(staffId), deviceId, "STAFF_REAUTH", staffId.toString(), "OK");
        return tokens.reauthenticated(staffSubject(account), familyId, deviceId, PWD);
    }

    /** A staff member's own password change: needs the current password (lockout-counted), clears the forced-change flag, ends the other sessions. */
    @Transactional(noRollbackFor = ApiException.class)
    public void changeStaffPassword(UUID staffId, UUID currentFamily, String current, String next) {
        Staff account = staff.findById(staffId).filter(s -> s.active).orElseThrow(() -> new ApiException(ErrorCode.TOKEN_INVALID, "access token invalid"));
        String key = "s:" + normalise(account.username);
        lockedCheck(key, Actor.staff(staffId), null, "STAFF_PASSWORD_CHANGE");
        if (!passwords.matches(current, account.passwordHash)) {
            lockout.recordFailure(key);
            audit.log(Actor.staff(staffId), null, "STAFF_PASSWORD_CHANGE", staffId.toString(), "WRONG_CURRENT");
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "current password is wrong");
        }
        if (passwords.matches(next, account.passwordHash)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "newPassword: must differ from the current password");
        }
        String refusal = PasswordPolicy.refusal(next, account.username, null);
        if (refusal != null) {
            throw new ApiException(ErrorCode.PASSWORD_TOO_WEAK, "newPassword: " + refusal);
        }
        lockout.clear(key);
        account.passwordHash = passwords.hash(next);
        account.mustChangePassword = false;
        staff.save(account);
        int ended = refreshTokens.revokeAllExcept(staffId, currentFamily, clock.instant());
        audit.log(Actor.staff(staffId), null, "STAFF_PASSWORD_CHANGE", staffId.toString(), "OK_SESSIONS_ENDED_" + ended);
    }

    private static TokenService.Subject staffSubject(Staff account) {
        return new TokenService.Subject(STAFF, account.id, account.role.name(), account.mustChangePassword);
    }

    /** Rotation: every use of a refresh token retires it and issues the next one in the same family. */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair refresh(String rawToken, UUID deviceId) {
        return refresh(rawToken, deviceId, false);
    }

    /** `staffOnly`: the web cookie route. A member's token presented there is simply invalid; it is neither used nor revoked. */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair refresh(String rawToken, UUID deviceId, boolean staffOnly) {
        Instant now = clock.instant();
        RefreshToken token = refreshTokens.lockByHash(Hashing.sha256Hex(rawToken)).orElse(null);
        if (token == null || token.revokedAt != null || !token.expiresAt.isAfter(now) || (staffOnly && token.subjectType != STAFF)) {
            audit.log(Actor.ANON, deviceId, "REFRESH", null, "INVALID");
            throw new ApiException(ErrorCode.TOKEN_INVALID, "refresh token invalid");
        }
        Actor actor = new Actor(token.subjectType.name(), token.subjectId.toString());
        if (token.usedAt != null) {
            // A retired token came back: someone holds a copy. Kill the whole family, the thief and the owner both.
            refreshTokens.revokeFamily(token.familyId, now);
            audit.log(actor, deviceId, "REFRESH", token.familyId.toString(), "REUSE_FAMILY_REVOKED");
            throw new ApiException(ErrorCode.TOKEN_REUSED, "refresh token was already used; sign in again");
        }
        if (!token.deviceId.equals(deviceId)) {
            refreshTokens.revokeFamily(token.familyId, now);
            audit.log(actor, deviceId, "REFRESH", token.familyId.toString(), "DEVICE_MISMATCH_FAMILY_REVOKED");
            throw new ApiException(ErrorCode.TOKEN_INVALID, "refresh token invalid");
        }
        TokenService.Subject subject = resubject(token);
        if (subject == null) {
            refreshTokens.revokeFamily(token.familyId, now);
            audit.log(actor, deviceId, "REFRESH", token.familyId.toString(), "SUBJECT_GONE");
            throw new ApiException(ErrorCode.TOKEN_INVALID, "refresh token invalid");
        }
        token.usedAt = now;
        audit.log(actor, deviceId, "REFRESH", token.familyId.toString(), "OK");
        return tokens.issue(subject, token.deviceId, token.method, token.cardId, token.familyId, token.familyStartedAt, token.deviceName);
    }

    /** Always 204 for the caller: a probe learns nothing about which tokens exist. */
    @Transactional
    public void logout(String rawToken) {
        refreshTokens.lockByHash(Hashing.sha256Hex(rawToken)).ifPresent(t -> {
            refreshTokens.revokeFamily(t.familyId, clock.instant());
            audit.log(new Actor(t.subjectType.name(), t.subjectId.toString()), t.deviceId, "LOGOUT", t.familyId.toString(), "OK");
        });
    }

    /**
     * When the member may change the password next: null = now. The forced first change and an account that never changed it are free;
     * otherwise {@code passwordChangeInterval} (10 days) after the last change.
     */
    public Instant nextPasswordChangeAt(Member member) {
        if (member.mustChangePassword || member.passwordChangedAt == null) {
            return null;
        }
        Instant next = member.passwordChangedAt.plus(passwordChangeInterval);
        return next.isAfter(clock.instant()) ? next : null;
    }

    private void requireChangeAllowed(Member member) {
        Instant next = nextPasswordChangeAt(member);
        if (next != null) {
            throw new ApiException(ErrorCode.PASSWORD_CHANGE_TOO_SOON, "you changed your password recently; try again later", null,
                    java.util.Map.of("nextAllowedAt", next.toString()));
        }
    }

    /** Step 1 of a password change: tells the member at once when the 10-day rule blocks it, else mails the code. */
    @Transactional
    public EmailCodes.CodeSent requestPasswordChangeCode(UUID memberId) {
        Member member = members.findById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        requireChangeAllowed(member);
        if (!mails.passwordChangeCode(member.email, member.fullName, codes.issue(EmailCodes.Purpose.PASSWORD_CHANGE, member.email))) {
            throw new ApiException(ErrorCode.MAIL_UNAVAILABLE, "the mail could not be sent; try again later");
        }
        return codes.sent();
    }

    /**
     * Step 2. Checks in the order of API.md: the email code, the current password (counted by the lockout), the 10-day rule, the
     * policy. The code is used up only on success, so a mistake after it does not cost a new code. Then every other session ends and
     * the member is mailed, with the one-time link that recovers the account if it was not them.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void changePassword(UUID memberId, UUID currentFamily, String current, String next, String code, String deviceName) {
        Member member = members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        String key = "m:" + normalise(member.email);
        lockedCheck(key, Actor.member(memberId), null, "PASSWORD_CHANGE");
        codes.check(EmailCodes.Purpose.PASSWORD_CHANGE, member.email, code);
        if (!passwords.matches(current, member.passwordHash)) {
            lockout.recordFailure(key);
            audit.log("PASSWORD_CHANGE", memberId.toString(), "WRONG_CURRENT");
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "current password is wrong");
        }
        requireChangeAllowed(member);
        if (passwords.matches(next, member.passwordHash)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "newPassword: must differ from the current password");
        }
        String refusal = PasswordPolicy.refusal(next, member.email, member.fullName);
        if (refusal != null) {
            throw new ApiException(ErrorCode.PASSWORD_TOO_WEAK, "newPassword: " + refusal);
        }
        codes.consume(EmailCodes.Purpose.PASSWORD_CHANGE, member.email);
        lockout.clear(key);
        Instant now = clock.instant();
        member.passwordHash = passwords.hash(next);
        member.mustChangePassword = false;
        member.passwordChangedAt = now;
        members.save(member);
        int ended = refreshTokens.revokeAllExcept(memberId, currentFamily, now);
        trustedDevices.forgetAllBut(memberId, currentFamily);
        audit.log("PASSWORD_CHANGE", memberId.toString(), "OK_SESSIONS_ENDED_" + ended);
        String recovery = accountTokens.issue(AccountTokens.Kind.RECOVERY, member.email, memberId, Duration.ofDays(7));
        mails.passwordChanged(member.email, member.fullName, now, deviceName, recovery);
    }

    private void lockedCheck(String key, Actor actor, UUID deviceId, String action) {
        try {
            lockout.assertNotLocked(key);
        } catch (ApiException locked) {
            audit.log(actor, deviceId, action, null, "LOCKED");
            throw locked;
        }
    }

    private TokenService.Subject resubject(RefreshToken token) {
        if (token.subjectType == MEMBER) {
            Optional<Member> member = members.findById(token.subjectId);
            // A suspended member keeps no session: the family is revoked by the caller (ASVS 7.4.2).
            if (member.isEmpty() || member.get().status != Member.Status.ACTIVE
                    || (token.cardId != null && !cardActive(token.cardId))) {
                return null;
            }
            return memberSubject(member.get());
        }
        return staff.findById(token.subjectId).filter(s -> s.active).map(AuthService::staffSubject).orElse(null);
    }

    private boolean cardActive(String cardId) {
        return cards.findById(cardId).map(c -> c.status == Card.Status.ACTIVE).orElse(false);
    }

    public static TokenService.Subject memberSubject(Member member) {
        return new TokenService.Subject(MEMBER, member.id, "MEMBER", member.mustChangePassword);
    }

    private static String normalise(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }
}
