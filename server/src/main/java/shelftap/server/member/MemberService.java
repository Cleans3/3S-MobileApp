package shelftap.server.member;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import shelftap.server.account.EmailCodes;
import shelftap.server.audit.AuditService;
import shelftap.server.auth.LockoutService;
import shelftap.server.auth.SessionService;
import shelftap.server.card.Card;
import shelftap.server.card.CardRepository;
import shelftap.server.loan.Retention;
import shelftap.server.security.PasswordPolicy;
import shelftap.server.security.Passwords;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class MemberService {
    /** `MemberSummary` of API.md: what a search list shows, national ID masked. */
    public record MemberSummary(UUID memberId, String fullName, String email, String memberType, List<Member.Discount> discounts, String status,
                                String cccdMasked, boolean identityVerified) {
        static MemberSummary of(Member m) {
            return new MemberSummary(m.id, m.fullName, m.email, m.memberType().name(), m.discounts(), m.status.name(),
                    m.cccd == null ? null : maskCccd(m.cccd), m.identityVerified);
        }
    }

    /** `MemberDetail` of API.md: the full record the desk writes into the card profile. No password hash, no history. */
    public record MemberDetail(UUID memberId, String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                               String memberType, List<Member.Discount> discounts, String status, boolean mustChangePassword, Instant createdAt,
                               List<MemberCard> cards, boolean identityVerified) {
    }

    /** `MemberCard` of API.md. The key itself is never returned, only whether one is registered. */
    public record MemberCard(String cardId, String status, Instant issuedAt, boolean keyRegistered) {
        static MemberCard of(Card c) {
            return new MemberCard(c.cardId, c.status.name(), c.issuedAt, c.publicKeyModulus != null);
        }
    }

    private final MemberRepository members;
    private final CardRepository cards;
    private final Passwords passwords;
    private final Retention retention;
    private final SessionService sessions;
    private final AuditService audit;
    private final Clock clock;
    private final shelftap.server.config.LibraryCalendar calendar;
    private final PiiCipher pii;
    private final LockoutService lockout;

    MemberService(MemberRepository members, CardRepository cards, Passwords passwords, Retention retention,
                  SessionService sessions, AuditService audit, Clock clock, shelftap.server.config.LibraryCalendar calendar,
                  PiiCipher pii, LockoutService lockout) {
        this.lockout = lockout;
        this.calendar = calendar;
        this.pii = pii;
        this.members = members;
        this.cards = cards;
        this.passwords = passwords;
        this.retention = retention;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
    }

    public Member get(UUID memberId) {
        return members.findById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
    }

    /** Staff search: part of name or email, or a whole phone number or CCCD. Ordered by name, then id so pages are stable. */
    public PageDto<MemberSummary> search(String q, int page, int size) {
        String pattern = "%" + escapeLike(q.toLowerCase(Locale.ROOT)) + "%";
        var result = members.search(q, pattern, pii.index(q), PageRequest.of(page, size, Sort.by("fullName", "id")));
        return new PageDto<>(result.getContent().stream().map(MemberSummary::of).toList(), page, size, result.getTotalElements());
    }

    /** Staff reads one member's full record with every card. The read is audited: it exposes the national ID (Law 91/2025/QH15, Decree 356/2025/NĐ-CP). */
    @Transactional
    public MemberDetail detail(UUID memberId) {
        Member m = get(memberId);
        audit.log("MEMBER_VIEW", memberId.toString(), "OK");
        return toDetail(m);
    }

    private MemberDetail toDetail(Member m) {
        List<MemberCard> memberCards = cards.findByMemberIdOrderByIssuedAtDesc(m.id).stream().map(MemberCard::of).toList();
        return new MemberDetail(m.id, m.fullName, m.email, m.dateOfBirth, m.cccd, m.phone, m.memberType().name(), m.discounts(), m.status.name(),
                m.mustChangePassword, m.createdAt, memberCards, m.identityVerified);
    }

    /**
     * Staff corrects a member's profile. Row lock like {@link #setStatus}; a duplicate email or CCCD (another member's) is a 409, also
     * when two edits race into the unique index. The audit row names the member only, never the values.
     */
    @Transactional
    public MemberDetail update(UUID memberId, String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                               Set<Member.Discount> discounts) {
        Member m = members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        String mail = email.strip();
        if (members.emailTakenByOther(mail, memberId) || members.existsByCccdIdxAndIdNot(pii.index(cccd), memberId)) {
            throw new ApiException(ErrorCode.CONFLICT, "email or cccd: already registered to another member");
        }
        m.fullName = fullName.strip();
        m.email = mail;
        m.dateOfBirth = dateOfBirth;
        m.cccd = cccd;
        m.phone = phone;
        m.setDiscounts(discounts);
        m.identityVerified = true; // the desk saved the profile it checked against the ID
        try {
            members.saveAndFlush(m);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw new ApiException(ErrorCode.CONFLICT, "email or cccd: already registered to another member");
        }
        audit.log("MEMBER_EDIT", memberId.toString(), "OK");
        return toDetail(m);
    }

    /** Verifies the member exists and records a staff read in the audit log (e.g. MEMBER_LOANS_VIEW, MEMBER_FINES_VIEW). */
    @Transactional
    public void auditView(UUID memberId, String action) {
        get(memberId);
        audit.log(action, memberId.toString(), "OK");
    }

    /** {@code ********1234}: enough for the desk to tell two namesakes apart in a list, not enough to reuse the number. */
    public static String maskCccd(String cccd) {
        if (cccd == null || cccd.length() <= 4) {
            return "****";
        }
        return "*".repeat(cccd.length() - 4) + cccd.substring(cccd.length() - 4);
    }

    public static String escapeLike(String q) {
        return q.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    /** Staff registers a member; the account starts with a one-time password the member must replace at first login. */
    @Transactional
    public UUID register(String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                         Set<Member.Discount> discounts, String initialPassword) {
        if (members.emailTaken(email) || members.existsByCccdIdx(pii.index(cccd))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "email or cccd: already registered");
        }
        Member member = new Member();
        member.fullName = fullName.strip();
        member.email = email.strip();
        member.dateOfBirth = dateOfBirth;
        member.cccd = cccd;
        member.phone = phone;
        member.setDiscounts(discounts);
        member.status = Member.Status.ACTIVE;
        member.identityVerified = true;
        String refusal = PasswordPolicy.refusal(initialPassword, email, fullName);
        if (refusal != null) {
            throw new ApiException(ErrorCode.PASSWORD_TOO_WEAK, "initialPassword: " + refusal);
        }
        member.passwordHash = passwords.hash(initialPassword);
        member.mustChangePassword = true;
        member.historyEnabled = true;
        member.createdAt = clock.instant();
        member.feePaidUntil = calendar.today().plusYears(1);
        members.save(member);
        audit.log("MEMBER_REGISTER", member.id.toString(), "OK");
        return member.id;
    }

    /**
     * Staff suspends or reactivates a member. Suspending ends every session at once; the member can still log in, but the
     * loan, renewal and reservation checks refuse a member who is not ACTIVE.
     */
    @Transactional
    public void setStatus(UUID memberId, Member.Status status) {
        Member member = members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        member.status = status;
        members.save(member);
        audit.log("MEMBER_STATUS", memberId.toString(), status.name());
        if (status == Member.Status.SUSPENDED) {
            sessions.revokeAllFor(memberId);
        }
    }

    /**
     * An admin sets a member's password: no policy and no 10-day rule (owner decision for the demo, API.md). The old password stops
     * working everywhere, so every session and trusted device ends and the lockout is cleared.
     */
    @Transactional
    public void setPasswordByAdmin(UUID memberId, String password) {
        Member member = members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        member.passwordHash = passwords.hash(password);
        member.mustChangePassword = false;
        members.save(member);
        int ended = sessions.revokeAllFor(memberId);
        lockout.clear("m:" + EmailCodes.normalise(member.email));
        audit.log("MEMBER_PASSWORD", memberId.toString(), "OK_SESSIONS_ENDED_" + ended);
    }

    /** Turning history off is final for what is already stored: returned loans lose their member link now. */
    @Transactional
    public Member setHistoryEnabled(UUID memberId, boolean enabled) {
        Member member = get(memberId);
        member.historyEnabled = enabled;
        members.save(member);
        if (!enabled) {
            retention.anonymise(memberId, clock.instant());
            retention.scrubReadingAuditOf(memberId);
        }
        audit.log("PRIVACY_CHANGE", memberId.toString(), enabled ? "HISTORY_ON" : "HISTORY_OFF");
        return member;
    }
}
