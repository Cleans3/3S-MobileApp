package shelftap.server.wallet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Simulated QR top-ups and desk cash top-ups.
 * QR payload format is {@code SHELFTAP-TOPUP|<topupId>|<amountVnd>} (simulated; NOT real VietQR).
 */
@Service
public class TopupService {
    public static final long MIN_AMOUNT_VND = 10_000L;
    public static final long MAX_AMOUNT_VND = 2_000_000L;
    public static final Duration TOPUP_TTL = Duration.ofMinutes(10);

    public record TopupDto(UUID topupId, long amountVnd, String qrPayload, String status,
                           Instant expiresAt, Instant paidAt, boolean settle) {
        static TopupDto of(Topup t, Instant now) {
            Topup.Status effective = t.status == Topup.Status.PENDING && now.isAfter(t.expiresAt)
                    ? Topup.Status.EXPIRED : t.status;
            return new TopupDto(t.id, t.amountVnd, TopupService.qrPayload(t.id, t.amountVnd), effective.name(), t.expiresAt, t.paidAt, t.settle);
        }
    }

    private final TopupRepository topups;
    private final MemberRepository members;
    private final WalletService wallet;
    private final FeeService fees;
    private final AuditService audit;
    private final BillService bills;
    private final Clock clock;
    private final long devDailyCap;
    private final java.time.ZoneId zone;

    TopupService(TopupRepository topups, MemberRepository members, WalletService wallet,
                 FeeService fees, AuditService audit, Clock clock, ShelfTapProperties props, BillService bills) {
        this.bills = bills;
        this.devDailyCap = props.wallet().devTopupDailyCap();
        this.zone = props.libraryZone();
        this.topups = topups;
        this.members = members;
        this.wallet = wallet;
        this.fees = fees;
        this.audit = audit;
        this.clock = clock;
    }

    public static String qrPayload(UUID topupId, long amountVnd) {
        return "SHELFTAP-TOPUP|" + topupId + "|" + amountVnd;
    }

    @Transactional
    public TopupDto create(UUID memberId, long amountVnd) {
        validateAmount(amountVnd);
        if (!members.existsById(memberId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "member not found");
        }
        return order(memberId, amountVnd, false);
    }

    /** A top-up of exactly what the balance is short of; the limits of a free amount do not apply. */
    @Transactional
    public TopupDto createSettle(UUID memberId) {
        long shortfall = bills.billsFor(memberId).shortfallVnd();
        if (shortfall <= 0) {
            throw new ApiException(ErrorCode.CONFLICT, "nothing is short");
        }
        return order(memberId, shortfall, true);
    }

    private TopupDto order(UUID memberId, long amountVnd, boolean settle) {
        Instant now = clock.instant();
        Topup t = new Topup();
        t.memberId = memberId;
        t.amountVnd = amountVnd;
        t.settle = settle;
        t.status = Topup.Status.PENDING;
        t.createdAt = now;
        t.expiresAt = now.plus(TOPUP_TTL);
        t = topups.save(t);
        audit.log("WALLET_TOPUP_CREATE", t.id.toString(), "OK");
        return TopupDto.of(t, now);
    }

    public TopupDto getForMember(UUID memberId, UUID topupId) {
        Topup t = topups.findById(topupId)
                .filter(row -> memberId.equals(row.memberId))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "topup not found"));
        return TopupDto.of(t, clock.instant());
    }

    /**
     * Simulates the member's own bank transfer (dev profile only). Only the member who created the top-up may confirm it (anybody
     * else gets the same 404 as for an unknown id). Idempotent: confirming an already PAID topup returns it without crediting
     * again. An expired topup is rejected with 409 CONFLICT, and so is one that would take the member over the daily cap.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public TopupDto confirm(UUID memberId, UUID topupId) {
        Topup t = topups.lockById(topupId).filter(row -> memberId.equals(row.memberId))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "topup not found"));
        Instant now = clock.instant();
        if (t.status == Topup.Status.PAID) {
            return TopupDto.of(t, now);
        }
        if (t.status == Topup.Status.EXPIRED || now.isAfter(t.expiresAt)) {
            t.status = Topup.Status.EXPIRED;
            topups.save(t);
            audit.logOrSystem("WALLET_QR_TOPUP", topupId.toString(), "EXPIRED");
            throw new ApiException(ErrorCode.CONFLICT, "topup expired");
        }
        Instant startOfDay = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant();
        if (topups.paidSince(t.memberId, startOfDay) + t.amountVnd > devDailyCap) {
            audit.log("WALLET_QR_TOPUP", topupId.toString(), "DENIED_DAILY_CAP");
            throw new ApiException(ErrorCode.CONFLICT, "simulated top-ups are capped at " + devDailyCap + " VND a day");
        }
        // Credit first: if it fails, the topup stays PENDING (this method commits on ApiException).
        wallet.credit(t.memberId, t.amountVnd, WalletTx.Kind.TOPUP_QR, t.id);
        t.status = Topup.Status.PAID;
        t.paidAt = now;
        topups.save(t);
        audit.logOrSystem("WALLET_QR_TOPUP", topupId.toString(), "OK");
        if (t.settle) {
            bills.collect(t.memberId);
        } else {
            fees.chargeIfDue(t.memberId);
        }
        return TopupDto.of(t, now);
    }

    /** Staff cash top-up at the librarian desk. Credits wallet, audits, and triggers annual fee check if due. */
    @Transactional
    public WalletService.WalletDto cashTopup(UUID memberId, long amountVnd) {
        validateAmount(amountVnd);
        wallet.credit(memberId, amountVnd, WalletTx.Kind.TOPUP_CASH, null);
        audit.log("WALLET_CASH_TOPUP", memberId.toString(), "OK");
        fees.chargeIfDue(memberId);
        return wallet.walletFor(memberId);
    }

    private static void validateAmount(long amountVnd) {
        if (amountVnd < MIN_AMOUNT_VND || amountVnd > MAX_AMOUNT_VND) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "amountVnd must be between " + MIN_AMOUNT_VND + " and " + MAX_AMOUNT_VND);
        }
    }
}
