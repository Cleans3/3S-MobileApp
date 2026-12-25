package shelftap.server.wallet;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Staff wallet endpoints (role check LIBRARIAN/ADMIN is in SecurityConfig). */
@RestController
@RequestMapping("/api/members")
class WalletController {
    record CashTopupRequest(@NotNull Long amountVnd) {
    }

    private static final int MAX_SIZE = 50;

    private final WalletService wallet;
    private final TopupService topups;

    private final BillService bills;

    WalletController(WalletService wallet, TopupService topups, BillService bills) {
        this.bills = bills;
        this.wallet = wallet;
        this.topups = topups;
    }

    @GetMapping("/{memberId}/wallet")
    WalletService.WalletDto memberWallet(@PathVariable UUID memberId) {
        return wallet.staffWalletFor(memberId);
    }

    @PostMapping("/{memberId}/wallet/refund")
    WalletService.WalletDto refund(@PathVariable UUID memberId, @Valid @RequestBody CashTopupRequest request) {
        return wallet.refundCash(memberId, request.amountVnd());
    }

    @GetMapping("/{memberId}/bills")
    BillService.Bills bills(@PathVariable UUID memberId) {
        return bills.staffBillsFor(memberId);
    }

    @GetMapping("/{memberId}/payments")
    PageDto<BillService.Payment> payments(@PathVariable UUID memberId, @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || (long) page * Math.min(size, MAX_SIZE) > Integer.MAX_VALUE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "page or size out of range");
        }
        return bills.payments(memberId, page, Math.min(size, MAX_SIZE));
    }

    @PostMapping("/{memberId}/wallet/cash-topup")
    WalletService.WalletDto cashTopup(@PathVariable UUID memberId, @Valid @RequestBody CashTopupRequest request) {
        return topups.cashTopup(memberId, request.amountVnd());
    }
}
