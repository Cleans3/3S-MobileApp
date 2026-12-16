package shelftap.server.account;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.auth.AuthService;
import shelftap.server.auth.RefreshToken;
import shelftap.server.auth.TokenPair;
import shelftap.server.auth.TokenService;
import shelftap.server.auth.TrustedDevices;
import shelftap.server.config.LibraryCalendar;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.security.PasswordPolicy;
import shelftap.server.security.Passwords;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import static shelftap.server.account.AccountTokens.Kind.REGISTRATION;
import static shelftap.server.account.EmailCodes.Purpose.REGISTER;

/** Self-registration: email, then the code, then the password. The member row is written by {@link #complete} and by nothing before it. */
@Service
public class RegistrationService {
    static final Duration TOKEN_TTL = Duration.ofMinutes(15);

    public record Verified(String registrationToken, int expiresIn) {
    }

    private final MemberRepository members;
    private final EmailCodes codes;
    private final AccountTokens tokens;
    private final AccountMails mails;
    private final Passwords passwords;
    private final TokenService tokenService;
    private final TrustedDevices trustedDevices;
    private final AuditService audit;
    private final Clock clock;
    private final LibraryCalendar calendar;

    RegistrationService(MemberRepository members, EmailCodes codes, AccountTokens tokens, AccountMails mails, Passwords passwords,
                        TokenService tokenService, TrustedDevices trustedDevices, AuditService audit, Clock clock, LibraryCalendar calendar) {
        this.members = members;
        this.codes = codes;
        this.tokens = tokens;
        this.mails = mails;
        this.passwords = passwords;
        this.tokenService = tokenService;
        this.trustedDevices = trustedDevices;
        this.audit = audit;
        this.clock = clock;
        this.calendar = calendar;
    }

    /**
     * Always the same answer for a well-formed email, whether it has an account or not: a new email gets a code, a member gets a mail
     * that says so. Both paths pass the same throttle and the same mail round trip.
     */
    @Transactional
    public EmailCodes.CodeSent requestCode(String rawEmail) {
        String email = EmailCodes.normalise(rawEmail);
        boolean sent;
        if (members.emailTaken(email)) {
            codes.throttle(REGISTER, email);
            sent = mails.alreadyRegistered(email);
        } else {
            sent = mails.registrationCode(email, codes.issue(REGISTER, email));
        }
        if (!sent) {
            throw new ApiException(ErrorCode.MAIL_UNAVAILABLE, "the mail could not be sent; try again later");
        }
        return codes.sent();
    }

    @Transactional
    public Verified verify(String rawEmail, String code) {
        String email = EmailCodes.normalise(rawEmail);
        codes.check(REGISTER, email, code);
        codes.consume(REGISTER, email);
        return new Verified(tokens.issue(REGISTRATION, email, null, TOKEN_TTL), (int) TOKEN_TTL.toSeconds());
    }

    /** The token is consumed only after every check passed, so a weak password leaves it usable. */
    @Transactional
    public TokenPair complete(String token, String fullName, String password, UUID deviceId, String deviceName) {
        AccountTokens.Row row = tokens.find(REGISTRATION, token)
                .orElseThrow(() -> new ApiException(ErrorCode.REGISTRATION_EXPIRED, "registration expired; start again"));
        String name = fullName.strip();
        if (name.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "fullName: must not be blank");
        }
        String refusal = PasswordPolicy.refusal(password, row.email(), name);
        if (refusal != null) {
            throw new ApiException(ErrorCode.PASSWORD_TOO_WEAK, "password: " + refusal);
        }
        if (members.emailTaken(row.email())) {
            throw new ApiException(ErrorCode.CONFLICT, "this email already has an account");
        }
        if (!tokens.consume(REGISTRATION, token)) {
            throw new ApiException(ErrorCode.REGISTRATION_EXPIRED, "registration expired; start again");
        }
        Member m = new Member();
        m.fullName = name;
        m.email = row.email();
        m.memberType = Member.Type.PUBLIC;
        m.status = Member.Status.ACTIVE;
        m.passwordHash = passwords.hash(password);
        m.mustChangePassword = false;
        m.historyEnabled = true;
        m.identityVerified = false; // the desk checks the ID later
        m.createdAt = clock.instant();
        m.feePaidUntil = calendar.today(); // the annual fee is due
        try {
            members.saveAndFlush(m);
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(ErrorCode.CONFLICT, "this email already has an account");
        }
        audit.log(AuditService.Actor.member(m.id), deviceId, "MEMBER_SELF_REGISTER", m.id.toString(), "OK");
        trustedDevices.trust(m.id, deviceId);
        return tokenService.issue(AuthService.memberSubject(m), deviceId, RefreshToken.Method.PWD, null, null, null, deviceName);
    }
}
