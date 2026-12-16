package shelftap.server.account;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.auth.LockoutService;
import shelftap.server.auth.RefreshTokenRepository;
import shelftap.server.auth.TrustedDevices;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.security.PasswordPolicy;
import shelftap.server.security.Passwords;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.util.UUID;

import static shelftap.server.account.AccountTokens.Kind.RECOVERY;

/** The "Not you? Change password now" link: proves the mailbox again with a code, then sets a new password with no 10-day rule. */
@Service
public class RecoveryService {
    public record Sent(int resendAfter, int expiresIn, String emailMasked) {
    }

    private final MemberRepository members;
    private final EmailCodes codes;
    private final AccountTokens tokens;
    private final AccountMails mails;
    private final Passwords passwords;
    private final RefreshTokenRepository refreshTokens;
    private final TrustedDevices trustedDevices;
    private final LockoutService lockout;
    private final AuditService audit;
    private final Clock clock;

    RecoveryService(MemberRepository members, EmailCodes codes, AccountTokens tokens, AccountMails mails, Passwords passwords,
                    RefreshTokenRepository refreshTokens, TrustedDevices trustedDevices, LockoutService lockout, AuditService audit, Clock clock) {
        this.members = members;
        this.codes = codes;
        this.tokens = tokens;
        this.mails = mails;
        this.passwords = passwords;
        this.refreshTokens = refreshTokens;
        this.trustedDevices = trustedDevices;
        this.lockout = lockout;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Sent sendCode(String token) {
        Member m = member(token);
        if (!mails.recoveryCode(m.email, codes.issue(EmailCodes.Purpose.RECOVERY, m.email))) {
            throw new ApiException(ErrorCode.MAIL_UNAVAILABLE, "the mail could not be sent; try again later");
        }
        EmailCodes.CodeSent sent = codes.sent();
        return new Sent(sent.resendAfter(), sent.expiresIn(), mask(m.email));
    }

    /**
     * "Forgot password" from the login screen: always the same answer for a well-formed email. A member gets a code by mail; an unknown
     * address gets nothing, but runs the same throttle, so the answer and the 429 do not tell the two apart.
     */
    @Transactional
    public EmailCodes.CodeSent forgot(String rawEmail) {
        String email = EmailCodes.normalise(rawEmail);
        Member m = members.findByEmail(email).orElse(null);
        if (m == null) {
            codes.throttle(EmailCodes.Purpose.RECOVERY, email);
        } else if (!mails.recoveryCode(m.email, codes.issue(EmailCodes.Purpose.RECOVERY, m.email))) {
            throw new ApiException(ErrorCode.MAIL_UNAVAILABLE, "the mail could not be sent; try again later");
        }
        return codes.sent();
    }

    /** The forgot-password finish: the code replaces the link token. An unknown email behaves exactly like a member with no live code. */
    @Transactional
    public void forgotComplete(String rawEmail, String code, String newPassword) {
        String email = EmailCodes.normalise(rawEmail);
        Member found = members.findByEmail(email).orElse(null);
        if (found == null) {
            codes.check(EmailCodes.Purpose.RECOVERY, email, code); // no code exists for it: CODE_EXPIRED
            throw new ApiException(ErrorCode.CODE_EXPIRED, "the code expired; ask for a new one");
        }
        Member m = members.lockById(found.id).orElseThrow(RecoveryService::invalid);
        reset(m, code, newPassword, null);
    }

    /** Code and password are checked first; the token and the code are used up only when the new password is set. */
    @Transactional
    public void complete(String token, String code, String newPassword) {
        Member m = members.lockById(member(token).id).orElseThrow(RecoveryService::invalid);
        reset(m, code, newPassword, token);
    }

    /** Shared finish; {@code token} is null for the forgot-password route, which has none to use up. */
    private void reset(Member m, String code, String newPassword, String token) {
        codes.check(EmailCodes.Purpose.RECOVERY, m.email, code);
        String refusal = PasswordPolicy.refusal(newPassword, m.email, m.fullName);
        if (refusal != null) {
            throw new ApiException(ErrorCode.PASSWORD_TOO_WEAK, "newPassword: " + refusal);
        }
        codes.consume(EmailCodes.Purpose.RECOVERY, m.email);
        if (token != null && !tokens.consume(RECOVERY, token)) {
            throw invalid();
        }
        m.passwordHash = passwords.hash(newPassword);
        m.mustChangePassword = false;
        m.passwordChangedAt = clock.instant();
        members.save(m);
        int ended = refreshTokens.revokeAllExcept(m.id, new UUID(0, 0), clock.instant());
        trustedDevices.forgetAllBut(m.id, null);
        lockout.clear("m:" + EmailCodes.normalise(m.email));
        audit.log(AuditService.Actor.member(m.id), null, "PASSWORD_RECOVERY", m.id.toString(), "OK_SESSIONS_ENDED_" + ended);
        mails.passwordRecovered(m.email, m.fullName, clock.instant());
    }

    private Member member(String token) {
        AccountTokens.Row row = tokens.find(RECOVERY, token).orElseThrow(RecoveryService::invalid);
        return members.findById(row.memberId()).orElseThrow(RecoveryService::invalid);
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.RECOVERY_INVALID, "this link is invalid or expired");
    }

    /** {@code a***@gmail.com}: enough to recognise the mailbox, not enough to learn the address. */
    static String mask(String email) {
        int at = email.indexOf('@');
        return at <= 1 ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
    }
}
