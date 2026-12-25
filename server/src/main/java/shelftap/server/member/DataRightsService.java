package shelftap.server.member;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.auth.LockoutService;
import shelftap.server.auth.RefreshTokenRepository;
import shelftap.server.auth.SessionService;
import shelftap.server.loan.Fine;
import shelftap.server.loan.FineRepository;
import shelftap.server.loan.LoanRepository;
import shelftap.server.loan.LoanViews;
import shelftap.server.loan.ReservationService;
import shelftap.server.wallet.WalletTxRepository;
import shelftap.server.loan.Retention;
import shelftap.server.security.Passwords;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** The member's rights over their own data (Law 91/2025/QH15): to see everything kept about them, and to have the account erased. */
@Service
public class DataRightsService {
    public record Profile(UUID memberId, String fullName, String email, LocalDate dateOfBirth, String phone, String cccd, String memberType,
                          List<Member.Discount> discounts, String status, boolean historyEnabled, Instant createdAt) {
    }

    public record FineItem(UUID fineId, UUID loanId, int amountVnd, Instant assessedAt, Instant paidAt, Fine.Kind kind) {
    }

    public record CardItem(String cardId, String status, Instant issuedAt) {
    }

    public record WalletTxItem(UUID txId, long amountVnd, String kind, UUID refId, long balanceAfter, Instant at) {
    }

    public record TopupItem(UUID topupId, long amountVnd, String status, Instant createdAt, Instant expiresAt, Instant paidAt) {
    }

    /** The whole ledger, oldest first (`GET /api/me/wallet` shows only the 20 most recent), and every top-up order. */
    public record WalletItem(long balanceVnd, LocalDate feePaidUntil, List<WalletTxItem> transactions, List<TopupItem> topups) {
    }

    public record Export(Instant exportedAt, Profile member, List<LoanViews.LoanDto> currentLoans, List<LoanViews.HistoryItem> history,
                         List<LoanViews.ReservationDto> reservations, List<FineItem> fines, WalletItem wallet,
                         List<SessionService.SessionItem> sessions, List<CardItem> cards) {
    }

    private final MemberRepository members;
    private final LoanRepository loans;
    private final FineRepository fines;
    private final LoanViews views;
    private final SessionService sessions;
    private final RefreshTokenRepository refreshTokens;
    private final ReservationService reservations;
    private final Retention retention;
    private final LockoutService lockout;
    private final Passwords passwords;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final Clock clock;

    DataRightsService(MemberRepository members, LoanRepository loans, FineRepository fines, LoanViews views, SessionService sessions,
                      RefreshTokenRepository refreshTokens, ReservationService reservations, Retention retention, LockoutService lockout, Passwords passwords, JdbcClient jdbc,
                      AuditService audit, Clock clock) {
        this.members = members;
        this.loans = loans;
        this.fines = fines;
        this.views = views;
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.reservations = reservations;
        this.retention = retention;
        this.lockout = lockout;
        this.passwords = passwords;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Export export(UUID memberId, UUID currentSession) {
        Member m = members.findById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        List<FineItem> fineItems = fines.findByMemberIdOrderByAssessedAtDesc(memberId).stream()
                .map((Fine f) -> new FineItem(f.id, f.loanId, f.amountVnd, f.assessedAt, f.paidAt, f.kind)).toList();
        List<CardItem> cards = jdbc.sql("select card_id, status, issued_at from card where member_id = :m order by issued_at")
                .param("m", memberId)
                .query((rs, n) -> new CardItem(rs.getString("card_id"), rs.getString("status"), rs.getObject("issued_at", OffsetDateTime.class).toInstant())).list();
        List<WalletTxItem> ledger = jdbc.sql("select id, amount_vnd, kind, ref_id, balance_after, at from wallet_tx where member_id = :m order by at, "
                        + WalletTxRepository.SAME_SECOND + " desc, id desc")
                .param("m", memberId)
                .query((rs, n) -> new WalletTxItem(rs.getObject("id", UUID.class), rs.getLong("amount_vnd"), rs.getString("kind"),
                        rs.getObject("ref_id", UUID.class), rs.getLong("balance_after"), rs.getObject("at", OffsetDateTime.class).toInstant())).list();
        List<TopupItem> topups = jdbc.sql("select id, amount_vnd, status, created_at, expires_at, paid_at from topup where member_id = :m order by created_at, id")
                .param("m", memberId)
                .query((rs, n) -> new TopupItem(rs.getObject("id", UUID.class), rs.getLong("amount_vnd"), rs.getString("status"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                        instantOrNull(rs.getObject("paid_at", OffsetDateTime.class)))).list();
        audit.log("DATA_EXPORT", memberId.toString(), "OK");
        return new Export(clock.instant(),
                new Profile(m.id, m.fullName, m.email, m.dateOfBirth, m.phone, m.cccd, m.memberType().name(), m.discounts(), m.status.name(), m.historyEnabled, m.createdAt),
                views.current(memberId), m.historyEnabled ? views.history(memberId) : List.of(), views.reservations(memberId, false), fineItems,
                new WalletItem(m.balanceVnd, m.feePaidUntil, ledger, topups), sessions.list(memberId, currentSession), cards);
    }

    private static Instant instantOrNull(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }

    /**
     * Erases the account. Refused (nothing changes) while a book is out or a fine is unpaid: the library still has a claim.
     * Also refused while the wallet has a balance (the member's money) or any ledger row: `wallet_tx` is append-only and
     * points at the member row, so the member row cannot go; the library desk settles those cases by hand.
     * Returned loans lose the member link and the audit rows of their reading lose the actor (Retention does both), open
     * reservations are cancelled (a held copy passes to the next waiter) and deleted, fines and cards are deleted, every
     * session is revoked, then the member row goes. Audit rows about security events keep an actor id that now points at nobody,
     * until the audit retention period clears it.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void erase(UUID memberId, String password) {
        Member m = members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        String key = "m:" + m.email.strip().toLowerCase(Locale.ROOT);
        lockout.assertNotLocked(key);
        if (!passwords.matches(password, m.passwordHash)) {
            lockout.recordFailure(key);
            audit.log("ACCOUNT_ERASE", memberId.toString(), "WRONG_PASSWORD");
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "password is wrong");
        }
        lockout.clear(key);
        remove(m, "ACCOUNT_ERASE", "return your books, pay your fines and settle your wallet at the library desk first");
    }

    /**
     * An admin removes a member account (`DELETE /api/members/{memberId}`): the same open-items checks and the same removal
     * as {@link #erase}, without the member's password. The audit row names the admin.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void deleteByStaff(UUID memberId) {
        Member m = members.lockById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        remove(m, "MEMBER_DELETE", "the member still has a book out, an unpaid fine or wallet money; settle those at the desk first");
    }

    private void remove(Member m, String action, String openItemsMessage) {
        UUID memberId = m.id;
        boolean hasLedger = jdbc.sql("select exists (select 1 from wallet_tx where member_id = :m)").param("m", memberId).query(Boolean.class).single();
        if (loans.countByMemberIdAndReturnedAtIsNull(memberId) > 0 || fines.existsByMemberIdAndPaidAtIsNull(memberId)
                || m.balanceVnd > 0 || hasLedger) {
            audit.log(action, memberId.toString(), "DENIED_" + ErrorCode.ACCOUNT_HAS_OPEN_ITEMS);
            throw new ApiException(ErrorCode.ACCOUNT_HAS_OPEN_ITEMS, openItemsMessage);
        }
        Instant now = clock.instant();
        retention.anonymise(memberId, now);
        for (UUID reservation : jdbc.sql("select id from reservation where member_id = :m and status in ('WAITING', 'READY')")
                .param("m", memberId).query(UUID.class).list()) {
            reservations.cancel(memberId, reservation);
        }
        jdbc.sql("delete from reservation where member_id = :m").param("m", memberId).update();
        retention.scrubReadingAuditOf(memberId); // after the cancellations above, which write audit rows of their own
        jdbc.sql("delete from fine where member_id = :m").param("m", memberId).update();
        jdbc.sql("delete from topup where member_id = :m").param("m", memberId).update(); // never paid: a paid one has a ledger row
        jdbc.sql("delete from card_challenge where card_id in (select card_id from card where member_id = :m)").param("m", memberId).update();
        jdbc.sql("delete from card where member_id = :m").param("m", memberId).update();
        refreshTokens.revokeAllExcept(memberId, new UUID(0, 0), now);
        audit.log(action, memberId.toString(), "OK");
        members.delete(m);
    }
}
