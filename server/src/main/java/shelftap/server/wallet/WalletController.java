package shelftap.server.wallet;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Staff wallet endpoints (role check LIBRARIAN/ADMIN is in SecurityConfig). */
@RestController
@RequestMapping("/api/members")
class WalletController {
    record CashTopupRequest(@NotNull Long amountVnd) {
    }

    private final WalletService wallet;
    private final TopupService topups;

    WalletController(WalletService wallet, TopupService topups) {
        this.wallet = wallet;
        this.topups = topups;
    }

    @GetMapping("/{memberId}/wallet")
    WalletService.WalletDto memberWallet(@PathVariable UUID memberId) {
        return wallet.staffWalletFor(memberId);
    }

    @PostMapping("/{memberId}/wallet/cash-topup")
    WalletService.WalletDto cashTopup(@PathVariable UUID memberId, @Valid @RequestBody CashTopupRequest request) {
        return topups.cashTopup(memberId, request.amountVnd());
    }
}
