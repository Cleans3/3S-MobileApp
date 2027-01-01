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

    public FakeMemberSession(FakeLibraryApi backend) {
        this.backend = Objects.requireNonNull(backend);
    }

    @Override
    public byte[] cardChallenge(String cardId) {
        return backend.issueChallenge(cardId);
    }

    @Override
    public void cardAuth(String cardId, byte[] nonce, byte[] signature) {
        activeMemberId = backend.authenticateCard(cardId, nonce, signature);
        activeCardId = cardId.strip().toUpperCase(java.util.Locale.ROOT);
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
    public Loan borrow(String tagId) {
        return backend.checkoutFor(requireMember(), tagId);
    }

    @Override
    public Loan renew(String loanId) {
        return backend.renewFor(requireMember(), loanId);
    }

    @Override
    public BookOffer bookOffer(String tagId) {
        return backend.offerFor(requireMember(), tagId);
    }

    @Override
    public List<Loan> requestLoans(List<String> tagIds, byte[] nonce, byte[] signature) {
        String member = requireMember();
        backend.verifyAtPoint(activeCardId, nonce, signature, "LOAN|"
                + String.join(",", tagIds.stream().sorted().toList()) + "|" + backend.depositTotal(tagIds));
        return backend.requestFor(member, tagIds);
    }

    @Override
    public boolean bookMayLeave(String gateKey, String tagId) {
        return backend.bookMayLeave(gateKey, tagId);
    }

    @Override
    public void reportBlocked() {
        requireMember();
        backend.blockCardOfSession(activeCardId);
        logout(); // the server revokes every token of that card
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
        return backend.confirmTopup(topupId); // like the dev endpoint: no session needed
    }

    @Override
    public Topup createTopup(long amountVnd, byte[] nonce, byte[] signature) {
        String member = requireMember();
        backend.verifyAtPoint(activeCardId, nonce, signature, "TOPUP|" + amountVnd);
        return backend.createTopupFor(member, amountVnd);
    }

    @Override
    public Fine payFineFromBalance(String fineId, byte[] nonce, byte[] signature) {
        String member = requireMember();
        backend.verifyAtPoint(activeCardId, nonce, signature, "FINE_PAY|" + fineId.strip().toLowerCase(java.util.Locale.ROOT));
        return backend.payFineFromBalanceFor(member, fineId);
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
