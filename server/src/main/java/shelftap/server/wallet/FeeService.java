package shelftap.server.wallet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.config.LibraryCalendar;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Annual membership fee collection. Checked after card authentication, after any top-up, and nightly via scheduler.
 */
@Service
public class FeeService {
    private final MemberRepository members;
    private final WalletService wallet;
    private final AuditService audit;
    private final ShelfTapProperties.Fees fees;
    private final LibraryCalendar calendar;

    FeeService(MemberRepository members, WalletService wallet, AuditService audit,
               ShelfTapProperties props, LibraryCalendar calendar) {
        this.members = members;
        this.wallet = wallet;
        this.audit = audit;
        this.fees = props.fees();
        this.calendar = calendar;
    }

    public long annualFeeFor(Member.Type type) {
        return fees.annualFor(type);
    }

    public boolean isFeeDue(Member member) {
        LocalDate today = calendar.today();
        return member.feePaidUntil != null && member.feePaidUntil.isBefore(today)
                && annualFeeFor(member.memberType) > 0;
    }

    /**
     * Charges the annual membership fee if {@code feePaidUntil < today} and the member has enough balance.
     * Advances {@code feePaidUntil} by 1 year (or to {@code today + 1 year} if more than a year behind).
     *
     * @return true if {@code feePaidUntil} was advanced
     */
    @Transactional(noRollbackFor = ApiException.class)
    public boolean chargeIfDue(UUID memberId) {
        Member m = members.lockById(memberId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        LocalDate today = calendar.today();
        if (m.feePaidUntil == null || !m.feePaidUntil.isBefore(today)) {
            return false;
        }
        long fee = annualFeeFor(m.memberType);
        if (fee <= 0) {
            m.feePaidUntil = advanceOneYear(m.feePaidUntil, today);
            members.save(m);
            return true;
        }
        if (m.balanceVnd < fee) {
            return false;
        }
        wallet.debit(memberId, fee, WalletTx.Kind.ANNUAL_FEE, null);
        m.feePaidUntil = advanceOneYear(m.feePaidUntil, today);
        members.save(m);
        audit.logOrSystem("ANNUAL_FEE", memberId.toString(), "OK");
        return true;
    }

    /** Members whose fee date has passed, for the nightly job ({@link AnnualFeeJob}). */
    public java.util.List<UUID> idsWithFeeDue() {
        return members.findIdsWithFeeDue(calendar.today());
    }

    static LocalDate advanceOneYear(LocalDate currentPaidUntil, LocalDate today) {
        LocalDate next = currentPaidUntil.plusYears(1);
        return next.isBefore(today) ? today.plusYears(1) : next;
    }
}
