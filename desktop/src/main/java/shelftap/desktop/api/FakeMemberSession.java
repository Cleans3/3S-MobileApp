package shelftap.desktop.api;

import java.util.List;
import java.util.Objects;

/**
 * In-memory {@link MemberSession} backed by a {@link FakeLibraryApi}, so cards issued, books borrowed/returned, and
 * fines paid share the same state in {@code SHELFTAP_API=fake} mode and in tests.
 */
public final class FakeMemberSession implements MemberSession {
    private final FakeLibraryApi backend;
    private volatile String activeMemberId;
    private volatile String activeCardId;
    private volatile boolean pinBoundLogin;

    public FakeMemberSession(FakeLibraryApi backend) {
        this.backend = Objects.requireNonNull(backend);
    }

    @Override
    public byte[] cardChallenge(String cardId) {
        return backend.issueChallenge(cardId);
    }

    @Override
    public void cardAuth(String cardId, byte[] nonce, byte[] signature, boolean pinBound) {
        activeMemberId = backend.authenticateCard(cardId, nonce, signature, pinBound);
        activeCardId = cardId.strip().toUpperCase(java.util.Locale.ROOT);
        pinBoundLogin = pinBound;
    }

    /** True when the current login was the PIN-bound one ({@code mode = CARD_PIN}, {@code amr = ["card","pin"]}). */
    public boolean pinBound() {
        return activeMemberId != null && pinBoundLogin;
    }

    @Override
    public boolean isActive() {
        return activeMemberId != null;
    }

    @Override
    public Me me() {
        return backend.memberMe(requireMember());
    }

    @Override
    public List<Loan> myLoans() {
        return backend.openLoansFor(requireMember());
    }

    @Override
    public List<Fine> myFines() {
        return backend.finesFor(requireMember());
    }

    @Override
    public List<Reservation> myReservations() {
        return backend.reservationsFor(requireMember());
    }

    @Override
    public Bills bills() {
        return backend.billsFor(requireMember());
    }

    @Override
    public Bills payBills() {
        String member = requireMember();
        if (!pinBound()) {
            throw new ApiException(403, "STEP_UP_REQUIRED");
        }
        return backend.payBillsFor(member);
    }

    @Override
    public Topup createSettleTopup() {
        String member = requireMember();
        if (!pinBound()) {
            throw new ApiException(403, "STEP_UP_REQUIRED");
        }
        return backend.createSettleTopupFor(member);
    }

    @Override
    public Loan borrow(String tagId) {
        return backend.checkoutFor(requireMember(), tagId);
    }

    @Override
    public Loan renew(String loanId) {
        return backend.renewFor(requireMember(), loanId);
    }

    @Override
    public ReturnResult returnBook(String tagId) {
        return backend.returnFor(tagId, requireMember());
    }

    @Override
    public void reportBlocked(String cardId, byte[] nonce, byte[] signature) {
        backend.blockCardByCard(cardId, nonce, signature);
        if (activeCardId != null && activeCardId.equals(cardId.strip().toUpperCase(java.util.Locale.ROOT))) {
            logout(); // the server revokes every token of that card
        }
    }

    @Override
    public Wallet wallet() {
        return backend.walletFor(requireMember());
    }

    @Override
    public Topup createTopup(long amountVnd) {
        return backend.createTopupFor(requireMember(), amountVnd);
    }

    @Override
    public Topup topupStatus(String topupId) {
        return backend.topupFor(requireMember(), topupId);
    }

    @Override
    public Topup devConfirmTopup(String topupId) {
        // like the dev endpoint since B4: the owner's session, and a PIN-bound (or password) login
        String member = requireMember();
        if (!pinBound()) {
            throw new ApiException(403, "STEP_UP_REQUIRED");
        }
        return backend.confirmTopupFor(member, topupId);
    }

    @Override
    public Fine payFineFromBalance(String fineId) {
        return backend.payFineFromBalanceFor(requireMember(), fineId);
    }

    @Override
    public void logout() {
        activeMemberId = null;
        activeCardId = null;
    }

    private String requireMember() {
        String id = activeMemberId;
        if (id == null) {
            throw new ApiException(0, ApiException.NOT_LOGGED_IN);
        }
        return id;
    }
}
