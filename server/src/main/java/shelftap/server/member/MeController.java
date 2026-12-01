package shelftap.server.member;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.auth.AuthService;
import shelftap.server.card.CardService;
import shelftap.server.loan.FineRepository;
import shelftap.server.loan.FineService;
import shelftap.server.wallet.TopupService;
import shelftap.server.wallet.WalletService;
import shelftap.server.loan.LoanService;
import shelftap.server.loan.LoanViews;
import shelftap.server.security.JwtService.Caller;

import java.util.List;
import java.util.UUID;

/** Everything a signed-in member reads about themselves. The member is always the token's subject, never a path or body id. */
@RestController
@RequestMapping("/api/me")
class MeController {
    record Me(UUID memberId, String fullName, String email, String memberType, String status, boolean historyEnabled,
              boolean mustChangePassword, long balanceVnd, java.time.LocalDate feePaidUntil, long annualFeeVnd) {
        static Me of(Member m, long annualFeeVnd) {
            return new Me(m.id, m.fullName, m.email, m.memberType.name(), m.status.name(), m.historyEnabled, m.mustChangePassword,
                    m.balanceVnd, m.feePaidUntil, annualFeeVnd);
        }
    }

    record PasswordRequest(@NotBlank @Size(max = 128) String currentPassword, @NotBlank @Size(min = 10, max = 128) String newPassword) {
    }

    record PrivacyRequest(@NotNull Boolean historyEnabled) {
    }

    record TopupRequest(@NotNull Long amountVnd) {
    }

    record ReturnRequest(@NotBlank @Size(max = 16) String tagId) {
    }

    private final MemberService members;
    private final AuthService auth;
    private final LoanService loans;
    private final LoanViews views;
    private final FineRepository fines;
    private final WalletService wallet;
    private final TopupService topups;
    private final FineService fineService;
    private final CardService cards;

    MeController(MemberService members, AuthService auth, LoanService loans, LoanViews views, FineRepository fines,
                 WalletService wallet, TopupService topups, FineService fineService, CardService cards) {
        this.wallet = wallet;
        this.topups = topups;
        this.fineService = fineService;
        this.cards = cards;
        this.members = members;
        this.auth = auth;
        this.loans = loans;
        this.views = views;
        this.fines = fines;
    }

    @GetMapping
    Me me(@AuthenticationPrincipal Jwt jwt) {
        Member m = members.get(Caller.from(jwt).id());
        return Me.of(m, wallet.annualFeeFor(m.memberType));
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PasswordRequest request) {
        Caller caller = Caller.from(jwt);
        auth.changePassword(caller.id(), caller.familyId(), request.currentPassword(), request.newPassword());
    }

    @PutMapping("/privacy")
    Me privacy(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PrivacyRequest request) {
        Member m = members.setHistoryEnabled(Caller.from(jwt).requirePasswordLogin().id(), request.historyEnabled());
        return Me.of(m, wallet.annualFeeFor(m.memberType));
    }

    @GetMapping("/loans")
    List<LoanViews.LoanDto> loans(@AuthenticationPrincipal Jwt jwt) {
        return views.current(Caller.from(jwt).id());
    }

    @PostMapping("/returns")
    LoanViews.ReturnResultDto returnBook(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ReturnRequest request) {
        LoanService.ReturnedLoan returned = loans.returnByTag(request.tagId(), Caller.from(jwt).id());
        return new LoanViews.ReturnResultDto(
                views.loan(returned.loanId()).orElseThrow(),
                returned.fine() == null ? null : LoanViews.FineDto.of(returned.fine()));
    }

    @GetMapping("/history")
    List<LoanViews.HistoryItem> history(@AuthenticationPrincipal Jwt jwt) {
        UUID memberId = Caller.from(jwt).requirePasswordLogin().id();
        return members.get(memberId).historyEnabled ? views.history(memberId) : List.of();
    }

    @GetMapping("/reservations")
    List<LoanViews.ReservationDto> reservations(@AuthenticationPrincipal Jwt jwt) {
        return views.reservations(Caller.from(jwt).id());
    }

    @GetMapping("/fines")
    List<LoanViews.FineDto> fines(@AuthenticationPrincipal Jwt jwt) {
        return fines.findByMemberIdOrderByAssessedAtDesc(Caller.from(jwt).id()).stream()
                .map(LoanViews.FineDto::of).toList();
    }

    @PostMapping("/card/blocked")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cardBlocked(@AuthenticationPrincipal Jwt jwt) {
        Caller caller = Caller.from(jwt);
        cards.blockOwnCard(caller.id(), caller.familyId());
    }

    @GetMapping("/wallet")
    WalletService.WalletDto wallet(@AuthenticationPrincipal Jwt jwt) {
        return wallet.walletFor(Caller.from(jwt).id());
    }

    @PostMapping("/topups")
    @ResponseStatus(HttpStatus.CREATED)
    TopupService.TopupDto createTopup(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody TopupRequest request) {
        return topups.create(Caller.from(jwt).id(), request.amountVnd());
    }

    @GetMapping("/topups/{topupId}")
    TopupService.TopupDto topup(@AuthenticationPrincipal Jwt jwt, @org.springframework.web.bind.annotation.PathVariable UUID topupId) {
        return topups.getForMember(Caller.from(jwt).id(), topupId);
    }

    @PostMapping("/fines/{fineId}/pay-from-balance")
    LoanViews.FineDto payFromBalance(@AuthenticationPrincipal Jwt jwt, @org.springframework.web.bind.annotation.PathVariable UUID fineId) {
        return LoanViews.FineDto.of(fineService.payFromBalance(Caller.from(jwt).id(), fineId));
    }
}
