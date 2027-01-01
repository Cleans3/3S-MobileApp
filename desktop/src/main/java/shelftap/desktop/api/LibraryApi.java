package shelftap.desktop.api;

import java.security.interfaces.RSAPublicKey;
import java.util.List;
import java.util.Optional;

/**
 * The desktop's view of the ShelfTap server (staff endpoints of {@code server/API.md}). Every method throws
 * {@link ApiException} on failure; its {@link ApiException#getMessage()} is a Vietnamese message the UI can show as is.
 * Calls block, so the UI runs them off the JavaFX thread.
 *
 * <p>Implementations: {@link HttpLibraryApi} (the real server) and {@link FakeLibraryApi} (in memory); pick one with
 * {@link LibraryApis#create()}.
 */
public interface LibraryApi extends ManagementApi {
    /** Card statuses of API.md, the values {@link #setCardStatus} takes and {@link MemberCard#status()} holds. */
    String CARD_ACTIVE = "ACTIVE";
    String CARD_BLOCKED = "BLOCKED";
    String CARD_LOST = "LOST";
    String CARD_REVOKED = "REVOKED";
    List<String> CARD_STATUSES = List.of(CARD_ACTIVE, CARD_BLOCKED, CARD_LOST, CARD_REVOKED);

    /** Staff roles of the access token's {@code role} claim (SPEC.md §1). */
    String ROLE_LIBRARIAN = "LIBRARIAN";
    String ROLE_ADMIN = "ADMIN";

    /** Member types of API.md, for {@link NewMember#memberType()}. */
    List<String> MEMBER_TYPES = List.of("STUDENT", "STAFF", "PUBLIC");

    /** Default page size of {@code GET /api/members}; the server caps {@code size} at 50. */
    int DEFAULT_PAGE_SIZE = 20;

    /** {@code POST /api/staff/login}. A wrong username and a wrong password fail the same way ({@code INVALID_CREDENTIALS}). */
    void login(String username, String password);

    /** The librarian logged in now, or empty before {@link #login} and after {@link #logout}. */
    Optional<StaffSession> currentStaff();

    /** {@code POST /api/auth/logout}: revokes this session's refresh token on the server and forgets the tokens. */
    void logout();

    /** {@code POST /api/members}; returns the new {@code memberId}. */
    String createMember(NewMember member);

    /** First page of {@code GET /api/members?q=}: name, email or phone fragment, or a full 12-digit CCCD. */
    default List<MemberSummary> searchMembers(String q) {
        return searchMembers(q, 0, DEFAULT_PAGE_SIZE).items();
    }

    /** {@code GET /api/members?q=&page=&size=}, page 0-based, size 1..50. */
    Page<MemberSummary> searchMembers(String q, int page, int size);

    /** {@code GET /api/members/{memberId}}: the full record with every card, newest first. Audited on the server. */
    MemberDetail member(String memberId);

    /** {@code PUT /api/members/{memberId}}: edits the record and returns it. Does not rewrite the card profile. */
    default MemberDetail updateMember(String memberId, MemberUpdate update) {
        throw new UnsupportedOperationException("updateMember");
    }

    /** {@code POST /api/cards}: registers a new card for the member (revoking their other active/blocked cards). */
    IssuedCard createCard(String memberId);

    /**
     * {@code POST /api/cards/{cardId}/admin-response}: the server's answer to the card's 16-byte C4 challenge,
     * AES-128-ECB(K_admin, challenge), for an ACTIVE or BLOCKED card. K_admin itself never reaches the desktop.
     */
    byte[] adminResponse(String cardId, byte[] challenge);

    /**
     * {@code PUT /api/cards/{cardId}/public-key}: stores the card's RSA-2048 public key (C7 GET PUBLIC KEY, card-spec
     * §8 step 4). Write-once: the same key again succeeds, a different one fails with {@code KEY_ALREADY_REGISTERED}.
     */
    void registerPublicKey(String cardId, RSAPublicKey key);

    /** {@code GET /api/cards/{cardId}}: owner and server status of a card. Audited on the server. */
    default CardOwner cardOwner(String cardId) {
        throw new UnsupportedOperationException("cardOwner");
    }

    /** {@code PUT /api/cards/{cardId}/status}, one of {@link #CARD_STATUSES}. */
    void setCardStatus(String cardId, String status);

    /** {@code GET /api/members/{memberId}/loans}: open loans of the member (audited on the server). */
    List<Loan> memberLoans(String memberId);

    /** {@code GET /api/members/{memberId}/fines}: fines of the member, newest first. */
    List<Fine> memberFines(String memberId);

    /** {@code POST /api/desk/loans { memberId, tagId }}: desk checkout; the server decides. */
    Loan deskCheckout(String memberId, String tagId);

    /** {@code POST /api/desk/returns { tagId }}: desk check-in; returns the loan and any accrued fine. */
    ReturnResult deskReturn(String tagId);

    /** {@code POST /api/desk/returns { tagId, damageVnd }}: like {@link #deskReturn(String)}, with a damage charge. */
    ReturnResult deskReturn(String tagId, long damageVnd);

    /** {@code GET /api/desk/returns/{tagId}}: the borrowed copy and its overdue fine so far. */
    ReturnPreview returnPreview(String tagId);

    /** {@code GET /api/desk/tickets?state=}: PENDING, BORROWED, OVERDUE or CLOSED (audited). */
    List<Ticket> tickets(String state);

    /** {@code POST /api/desk/tickets/confirm { tagId }}: hands over the pending ticket of this book. */
    Loan confirmTicket(String tagId);

    /** {@code POST /api/desk/tickets/{loanId}/cancel}: cancels a pending ticket and refunds its deposit. */
    void cancelTicket(String loanId);

    /** {@code GET /api/admin/staff}: every staff account. Role ADMIN. */
    List<StaffAccount> staffAccounts();

    /** {@code POST /api/admin/staff}: a new librarian. Role ADMIN. */
    StaffAccount createStaff(String username, String password);

    /** {@code PUT /api/admin/staff/{id}}: lock or unlock ({@code active}) and/or a new password; null leaves it. */
    StaffAccount updateStaff(String staffId, Boolean active, String password);

    /** {@code POST /api/fines/{fineId}/pay}: records that an unpaid fine was collected at the desk. */
    Fine payFine(String fineId);

    /** {@code GET /api/members/{memberId}/wallet}: balance, fee status and 20 newest transactions (audited on the server). */
    Wallet memberWallet(String memberId);

    /** {@code POST /api/members/{memberId}/wallet/cash-topup { amountVnd }}: cash taken at the desk, 10 000 to 2 000 000 VND. */
    Wallet cashTopup(String memberId, long amountVnd);
}
