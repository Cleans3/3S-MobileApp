package shelftap.server.wallet;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.config.LibraryCalendar;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.loan.Fine;
import shelftap.server.loan.FineRepository;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** What a member owes (the annual fee and fines: overdue, lost or damaged; nothing else), paying it, and the history of what was paid. */
@Service
public class BillService {
    public record Bill(String kind, UUID refId, String title, long amountVnd, Long listPriceVnd, Integer discountPercent, LocalDate since, String fineKind) {
    }

    public record Bills(List<Bill> items, long totalVnd, long balanceVnd, long shortfallVnd) {
    }

    public record Payment(Instant at, String kind, String method, long amountVnd, String effect, UUID refId, String title, String fineKind) {
    }

    /** The ledger, plus the fines paid in cash at the desk, which have no ledger row. */
    private static final String PAYMENTS = """
            from (select w.at, case w.kind when 'ANNUAL_FEE' then 'ANNUAL_FEE' when 'FINE_PAYMENT' then 'FINE'
                                           when 'REFUND_CASH' then 'REFUND' when 'CHARGE_REFUND' then 'REFUND' else 'TOPUP' end as kind,
                         case w.kind when 'TOPUP_QR' then 'QR' when 'TOPUP_CASH' then 'CASH' when 'REFUND_CASH' then 'CASH'
                                     else 'BALANCE' end as method,
                         abs(w.amount_vnd) as amount_vnd, case when w.amount_vnd > 0 then 'CREDIT' else 'DEBIT' end as effect,
                         w.ref_id, case when w.kind in ('FINE_PAYMENT', 'CHARGE_REFUND') then w.ref_id end as fine_id, w.id
                    from wallet_tx w where w.member_id = :m
                  union all
                  select f.paid_at, 'FINE', 'CASH', f.amount_vnd, 'NONE', f.id, f.id, f.id
                    from fine f
                   where f.member_id = :m and f.paid_at is not null
                     and not exists (select 1 from wallet_tx w where w.member_id = :m and w.kind = 'FINE_PAYMENT' and w.ref_id = f.id)) p
            left join fine f on f.id = p.fine_id
            left join loan l on l.id = f.loan_id
            left join copy c on c.id = l.copy_id
            left join title t on t.id = c.title_id
            """;

    private final MemberRepository members;
    private final FineRepository fines;
    private final WalletService wallet;
    private final FeeService fees;
    private final AuditService audit;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final LibraryCalendar calendar;
    private final ShelfTapProperties.Fees policy;

    BillService(MemberRepository members, FineRepository fines, WalletService wallet, FeeService fees, AuditService audit,
                JdbcClient jdbc, Clock clock, LibraryCalendar calendar, ShelfTapProperties props) {
        this.members = members;
        this.fines = fines;
        this.wallet = wallet;
        this.fees = fees;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
        this.calendar = calendar;
        this.policy = props.fees();
    }

    public Bills billsFor(UUID memberId) {
        Member member = member(memberId);
        List<Bill> items = new ArrayList<>();
        if (fees.isFeeDue(member)) {
            int percent = policy.percentFor(member.discounts());
            items.add(new Bill("ANNUAL_FEE", null, null, policy.annualFor(member), percent == 0 ? null : policy.annualBaseVnd(),
                    percent == 0 ? null : percent, member.feePaidUntil, null));
        }
        items.addAll(jdbc.sql("""
                        select f.id, f.amount_vnd, f.assessed_at, f.kind, t.title
                        from fine f left join loan l on l.id = f.loan_id left join copy c on c.id = l.copy_id
                             left join title t on t.id = c.title_id
                        where f.member_id = :m and f.paid_at is null order by f.assessed_at, f.id""")
                .param("m", memberId)
                .query((rs, n) -> new Bill("FINE", rs.getObject("id", UUID.class), rs.getString("title"), rs.getLong("amount_vnd"), null, null,
                        calendar.dateOf(rs.getObject("assessed_at", OffsetDateTime.class).toInstant()), rs.getString("kind")))
                .list());
        long total = items.stream().mapToLong(Bill::amountVnd).sum();
        return new Bills(items, total, member.balanceVnd, Math.max(0, total - member.balanceVnd));
    }

    @Transactional
    public Bills staffBillsFor(UUID memberId) {
        Bills bills = billsFor(memberId);
        audit.log("MEMBER_BILLS_VIEW", memberId.toString(), "OK");
        return bills;
    }

    /** Everything owed, from the balance, or nothing. */
    @Transactional(noRollbackFor = ApiException.class) // the denial commits its audit row, before any write
    public Bills payAll(UUID memberId) {
        wallet.lock(memberId);
        if (billsFor(memberId).shortfallVnd() > 0) {
            audit.log("BILLS_PAY", memberId.toString(), "DENIED_" + ErrorCode.INSUFFICIENT_BALANCE);
            throw new ApiException(ErrorCode.INSUFFICIENT_BALANCE, "insufficient wallet balance");
        }
        collect(memberId);
        return billsFor(memberId);
    }

    /** The fee, then the fines oldest first, as far as the balance goes. */
    @Transactional
    public void collect(UUID memberId) {
        wallet.lock(memberId);
        fees.chargeIfDue(memberId);
        for (Bill bill : billsFor(memberId).items()) {
            if (!bill.kind().equals("FINE")) {
                continue;
            }
            Fine fine = fines.lockById(bill.refId()).orElseThrow();
            if (fine.paidAt != null) { // paid at the desk meanwhile
                continue;
            }
            if (member(memberId).balanceVnd < fine.amountVnd) {
                return;
            }
            wallet.debit(memberId, fine.amountVnd, WalletTx.Kind.FINE_PAYMENT, fine.id);
            fine.paidAt = clock.instant();
            fines.saveAndFlush(fine); // billsFor reads the fines with SQL
            audit.logOrSystem("FINE_PAY", fine.id.toString(), "OK_BALANCE");
        }
    }

    @Transactional
    public PageDto<Payment> payments(UUID memberId, int page, int size) {
        member(memberId);
        long total = jdbc.sql("select count(*) " + PAYMENTS).param("m", memberId).query(Long.class).single();
        List<Payment> items = jdbc.sql("select p.at, p.kind, p.method, p.amount_vnd, p.effect, p.ref_id, t.title, f.kind as fine_kind " + PAYMENTS
                        // within one second as in WalletTxRepository.SAME_SECOND, on this list's own kind names
                        + " order by p.at desc, case p.kind when 'REFUND' then 0 when 'FINE' then 1 when 'ANNUAL_FEE' then 2 else 3 end, p.id"
                        + " limit :size offset :offset")
                .param("m", memberId).param("size", size).param("offset", (long) page * size)
                .query((rs, n) -> new Payment(rs.getObject("at", OffsetDateTime.class).toInstant(), rs.getString("kind"), rs.getString("method"),
                        rs.getLong("amount_vnd"), rs.getString("effect"), rs.getObject("ref_id", UUID.class), rs.getString("title"), rs.getString("fine_kind")))
                .list();
        audit.log("MEMBER_PAYMENTS_VIEW", memberId.toString(), "OK");
        return new PageDto<>(items, page, size, total);
    }

    private Member member(UUID memberId) {
        return members.findById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
    }
}
