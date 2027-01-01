package shelftap.server.member;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import shelftap.server.audit.AuditService;
import shelftap.server.card.Card;
import shelftap.server.card.CardRepository;
import shelftap.server.loan.Retention;
import shelftap.server.security.Passwords;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class MemberService {
    /** `MemberSummary` of API.md: what a search list shows, national ID masked. */
    public record MemberSummary(UUID memberId, String fullName, String email, String memberType, String status, String cccdMasked) {
        static MemberSummary of(Member m) {
            return new MemberSummary(m.id, m.fullName, m.email, m.memberType.name(), m.status.name(), maskCccd(m.cccd));
        }
    }

    /** `MemberDetail` of API.md: the full record the desk writes into the card profile. No password hash, no history. */
    public record MemberDetail(UUID memberId, String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                               String memberType, String status, boolean mustChangePassword, Instant createdAt,
                               List<MemberCard> cards) {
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
    private final AuditService audit;
    private final Clock clock;
    private final shelftap.server.config.LibraryCalendar calendar;

    MemberService(MemberRepository members, CardRepository cards, Passwords passwords, Retention retention, AuditService audit,
                  Clock clock, shelftap.server.config.LibraryCalendar calendar) {
        this.calendar = calendar;
        this.members = members;
        this.cards = cards;
        this.passwords = passwords;
        this.retention = retention;
        this.audit = audit;
        this.clock = clock;
    }

    public Member get(UUID memberId) {
        return members.findById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
    }

    /** Staff search: part of name or email, or a whole phone number or CCCD. Ordered by name, then id so pages are stable. */
    public PageDto<MemberSummary> search(String q, int page, int size) {
        String pattern = "%" + escapeLike(q.toLowerCase(Locale.ROOT)) + "%";
        var result = members.search(q, pattern, PageRequest.of(page, size, Sort.by("fullName", "id")));
        return new PageDto<>(result.getContent().stream().map(MemberSummary::of).toList(), page, size, result.getTotalElements());
    }

    /** Staff reads one member's full record with every card. The read is audited: it exposes the national ID (Decree 13/2023). */
    @Transactional
    public MemberDetail detail(UUID memberId) {
        Member m = get(memberId);
        List<MemberCard> memberCards = cards.findByMemberIdOrderByIssuedAtDesc(memberId).stream().map(MemberCard::of).toList();
        audit.log("MEMBER_VIEW", memberId.toString(), "OK");
        return new MemberDetail(m.id, m.fullName, m.email, m.dateOfBirth, m.cccd, m.phone, m.memberType.name(), m.status.name(),
                m.mustChangePassword, m.createdAt, memberCards);
    }

    /** Verifies the member exists and records a staff read in the audit log (e.g. MEMBER_LOANS_VIEW, MEMBER_FINES_VIEW). */
    @Transactional
    public void auditView(UUID memberId, String action) {
        get(memberId);
        audit.log(action, memberId.toString(), "OK");
    }

    /** {@code ********1234}: enough for the desk to tell two namesakes apart in a list, not enough to reuse the number. */
    static String maskCccd(String cccd) {
        if (cccd == null || cccd.length() <= 4) {
            return "****";
        }
        return "*".repeat(cccd.length() - 4) + cccd.substring(cccd.length() - 4);
    }

    static String escapeLike(String q) {
        return q.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    /** Staff registers a member; the account starts with a one-time password the member must replace at first login. */
    @Transactional
    public UUID register(String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                         Member.Type type, String initialPassword) {
        if (members.emailTaken(email) || members.existsByCccd(cccd)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "email or cccd: already registered");
        }
        Member member = new Member();
        member.fullName = fullName.strip();
        member.email = email.strip();
        member.dateOfBirth = dateOfBirth;
        member.cccd = cccd;
        member.phone = phone;
        member.memberType = type;
        member.status = Member.Status.ACTIVE;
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
     * Staff edits a member's record. Password, wallet and fee date are left alone ({@link Member} is {@code @DynamicUpdate},
     * so only the changed columns are written). The card profile is not touched here; the desk rewrites it separately.
     */
    @Transactional
    public MemberDetail update(UUID memberId, String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                               Member.Type type, Member.Status status) {
        Member member = get(memberId);
        String newEmail = email.strip();
        if (!newEmail.equalsIgnoreCase(member.email) && members.emailTaken(newEmail)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "email: already registered");
        }
        if (!cccd.equals(member.cccd) && members.existsByCccd(cccd)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "cccd: already registered");
        }
        member.fullName = fullName.strip();
        member.email = newEmail;
        member.dateOfBirth = dateOfBirth;
        member.cccd = cccd;
        member.phone = phone;
        member.memberType = type;
        member.status = status;
        members.save(member);
        audit.log("MEMBER_UPDATE", memberId.toString(), "OK");
        return detail(memberId);
    }

    /** Turning history off is final for what is already stored: returned loans lose their member link now. */
    @Transactional
    public Member setHistoryEnabled(UUID memberId, boolean enabled) {
        Member member = get(memberId);
        member.historyEnabled = enabled;
        members.save(member);
        if (!enabled) {
            retention.anonymise(memberId, clock.instant());
        }
        audit.log("PRIVACY_CHANGE", memberId.toString(), enabled ? "HISTORY_ON" : "HISTORY_OFF");
        return member;
    }
}
