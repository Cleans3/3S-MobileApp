package shelftap.server.member;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.auth.AuthService;
import shelftap.server.auth.SessionService;
import shelftap.server.card.CardService;
import shelftap.server.loan.FineRepository;
import shelftap.server.loan.FineService;
import shelftap.server.wallet.TopupService;
import shelftap.server.wallet.BillService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.wallet.WalletService;
import shelftap.server.loan.LoanService;
import shelftap.server.loan.LoanViews;
import shelftap.server.loan.LossService;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.security.JwtService.Caller;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/** Everything a signed-in member reads about themselves. The member is always the token's subject, never a path or body id. */
@RestController
@RequestMapping("/api/me")
class MeController {
    record Me(UUID memberId, String fullName, String email, String memberType,
              List<Member.Discount> discounts, String status, boolean historyEnabled,
              boolean mustChangePassword, long balanceVnd, java.time.LocalDate feePaidUntil, long annualFeeVnd,
              boolean identityVerified, java.time.Instant passwordChangedAt, java.time.Instant nextPasswordChangeAt) {
        static Me of(Member m, long annualFeeVnd, java.time.Instant nextPasswordChangeAt) {
            return new Me(m.id, m.fullName, m.email, m.memberType().name(), m.discounts(), m.status.name(), m.historyEnabled, m.mustChangePassword,
                    m.balanceVnd, m.feePaidUntil, annualFeeVnd, m.identityVerified, m.passwordChangedAt, nextPasswordChangeAt);
        }
    }

    record PasswordRequest(@NotBlank @Size(max = 128) String currentPassword, @NotBlank @Size(min = 8, max = 128) String newPassword,
                           @NotBlank @jakarta.validation.constraints.Pattern(regexp = "\\d{6}") String code) {
    }

    record PrivacyRequest(@NotNull Boolean historyEnabled) {
    }

    record ErasureRequest(@NotBlank @Size(max = 128) String password) {
    }

    /** Exactly one of the two. */
    record TopupRequest(Long amountVnd, Boolean settle) {
    }

    record ReturnRequest(@NotBlank @Size(max = 16) String tagId) {
    }

    record ReportRequest(@NotNull shelftap.server.loan.LossService.Kind kind) {
    }

    private final MemberService members;
    private final AuthService auth;
    private final SessionService sessions;
    private final LoanService loans;
    private final LoanViews views;
    private final FineRepository fines;
    private final WalletService wallet;
    private final TopupService topups;
    private final BillService bills;
    private final FineService fineService;
    private final CardService cards;
    private final Clock clock;
    private final ShelfTapProperties props;
    private final DataRightsService dataRights;
    private final LossService losses;

    MeController(MemberService members, AuthService auth, SessionService sessions, LoanService loans, LoanViews views, FineRepository fines,
                 WalletService wallet, TopupService topups, FineService fineService, CardService cards, Clock clock, ShelfTapProperties props,
                 DataRightsService dataRights, BillService bills, LossService losses) {
        this.losses = losses;
        this.bills = bills;
        this.members = members;
        this.auth = auth;
        this.sessions = sessions;
        this.loans = loans;
        this.wallet = wallet;
        this.topups = topups;
        this.fineService = fineService;
        this.cards = cards;
        this.views = views;
        this.fines = fines;
        this.clock = clock;
        this.props = props;
        this.dataRights = dataRights;
    }

    /** A password login that is recent enough for the actions that expose or change personal data. */
    private Caller fresh(Jwt jwt) {
        return Caller.from(jwt).requireFreshPasswordLogin(clock.instant(), props.auth().stepUpAge());
    }

    @GetMapping
    Me me(@AuthenticationPrincipal Jwt jwt) {
        Member m = members.get(Caller.from(jwt).id());
        return Me.of(m, wallet.annualFeeFor(m), auth.nextPasswordChangeAt(m));
    }

    /** Mails the member the code that the password change needs (the second factor). A card session has no password to change. */
    @PostMapping("/password/code")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.ACCEPTED)
    shelftap.server.account.EmailCodes.CodeSent passwordCode(@AuthenticationPrincipal Jwt jwt) {
        return auth.requestPasswordChangeCode(Caller.from(jwt).requirePasswordLogin().id());
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PasswordRequest request) {
        Caller caller = Caller.from(jwt);
        auth.changePassword(caller.id(), caller.familyId(), request.currentPassword(), request.newPassword(), request.code(),
                sessions.deviceNameOf(caller.familyId()));
    }

    @GetMapping("/sessions")
    List<SessionService.SessionItem> sessions(@AuthenticationPrincipal Jwt jwt) {
        Caller caller = Caller.from(jwt);
        return sessions.list(caller.id(), caller.familyId());
    }

    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void endSession(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID sessionId) {
        sessions.revoke(fresh(jwt).id(), sessionId);
    }

    @DeleteMapping("/sessions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void endOtherSessions(@AuthenticationPrincipal Jwt jwt) {
        Caller caller = fresh(jwt);
        sessions.revokeOthers(caller.id(), caller.familyId());
    }

    @GetMapping("/export")
    DataRightsService.Export export(@AuthenticationPrincipal Jwt jwt) {
        Caller caller = fresh(jwt);
        return dataRights.export(caller.id(), caller.familyId());
    }

    @PostMapping("/erasure")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void erase(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ErasureRequest request) {
        dataRights.erase(fresh(jwt).id(), request.password());
    }

    @PutMapping("/privacy")
    Me privacy(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PrivacyRequest request) {
        Member m = members.setHistoryEnabled(fresh(jwt).id(), request.historyEnabled());
        return Me.of(m, wallet.annualFeeFor(m), auth.nextPasswordChangeAt(m));
    }

    @GetMapping("/loans")
    List<LoanViews.LoanDto> loans(@AuthenticationPrincipal Jwt jwt) {
        return views.current(Caller.from(jwt).id());
    }

    @PostMapping("/loans/{loanId}/report")
    @ResponseStatus(HttpStatus.CREATED)
    LoanViews.LoanDto report(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID loanId, @Valid @RequestBody ReportRequest request) {
        losses.report(Caller.from(jwt).id(), loanId, request.kind());
        return views.loan(loanId).orElseThrow();
    }

    @DeleteMapping("/loans/{loanId}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdrawReport(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID loanId) {
        losses.withdraw(Caller.from(jwt).id(), loanId);
    }

    @PostMapping("/returns")
    LoanViews.ReturnResultDto returnBook(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ReturnRequest request) {
        Caller caller = Caller.from(jwt);
        if (!caller.pinLogin()) {
            throw new ApiException(ErrorCode.STEP_UP_REQUIRED, "returns require a kiosk card session with PIN");
        }
        LoanService.ReturnedLoan returned = loans.returnByTag(request.tagId(), caller.id());
        LoanViews.LoanDto loan = views.loan(returned.loanId()).orElseThrow();
        // The member learns only that the copy is held (leave it at the desk), never for whom.
        boolean held = views.heldFor(loan.copyId()).isPresent();
        return new LoanViews.ReturnResultDto(loan, returned.fine() == null ? null : LoanViews.FineDto.of(returned.fine()), held, null);
    }

    @GetMapping("/history")
    List<LoanViews.HistoryItem> history(@AuthenticationPrincipal Jwt jwt) {
        UUID memberId = fresh(jwt).id();
        return members.get(memberId).historyEnabled ? views.history(memberId) : List.of();
    }

    @GetMapping("/reservations")
    List<LoanViews.ReservationDto> reservations(@AuthenticationPrincipal Jwt jwt) {
        Caller caller = Caller.from(jwt);
        // A closed reservation says what the member wanted to read: only a session that may read the history sees it.
        return views.reservations(caller.id(), !caller.hasFreshPasswordLogin(clock.instant(), props.auth().stepUpAge()));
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

    @GetMapping("/bills")
    BillService.Bills bills(@AuthenticationPrincipal Jwt jwt) {
        return bills.billsFor(Caller.from(jwt).id());
    }

    @PostMapping("/bills/pay")
    BillService.Bills payBills(@AuthenticationPrincipal Jwt jwt) {
        return bills.payAll(Caller.from(jwt).requireMoneyAuth().id());
    }

    @PostMapping("/topups")
    @ResponseStatus(HttpStatus.CREATED)
    TopupService.TopupDto createTopup(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody TopupRequest request) {
        UUID memberId = Caller.from(jwt).requireMoneyAuth().id();
        boolean settle = Boolean.TRUE.equals(request.settle());
        if (settle == (request.amountVnd() != null)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "send either amountVnd or settle");
        }
        return settle ? topups.createSettle(memberId) : topups.create(memberId, request.amountVnd());
    }

    @GetMapping("/topups/{topupId}")
    TopupService.TopupDto topup(@AuthenticationPrincipal Jwt jwt, @org.springframework.web.bind.annotation.PathVariable UUID topupId) {
        return topups.getForMember(Caller.from(jwt).id(), topupId);
    }

    @PostMapping("/fines/{fineId}/pay-from-balance")
    LoanViews.FineDto payFromBalance(@AuthenticationPrincipal Jwt jwt, @org.springframework.web.bind.annotation.PathVariable UUID fineId) {
        return LoanViews.FineDto.of(fineService.payFromBalance(Caller.from(jwt).requireMoneyAuth().id(), fineId));
    }
}
