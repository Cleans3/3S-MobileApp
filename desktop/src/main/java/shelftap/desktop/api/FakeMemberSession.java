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
    public ReturnResult returnBook(String tagId) {
        return backend.returnFor(tagId, requireMember());
    }

    @Override
    public void logout() {
        activeMemberId = null;
    }

    private String requireMember() {
        String id = activeMemberId;
        if (id == null) {
            throw new ApiException(0, ApiException.NOT_LOGGED_IN);
        }
        return id;
    }
}
