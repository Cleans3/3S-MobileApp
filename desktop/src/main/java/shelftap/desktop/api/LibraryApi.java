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
public interface LibraryApi {
    /** Card statuses of API.md, the values {@link #setCardStatus} takes and {@link MemberCard#status()} holds. */
    String CARD_ACTIVE = "ACTIVE";
    String CARD_BLOCKED = "BLOCKED";
    String CARD_LOST = "LOST";
    String CARD_REVOKED = "REVOKED";
    List<String> CARD_STATUSES = List.of(CARD_ACTIVE, CARD_BLOCKED, CARD_LOST, CARD_REVOKED);

    /** The fee discount add-ons of API.md, for {@link NewMember#discounts()}. */
    List<String> DISCOUNTS = List.of("STUDENT", "STAFF");

    /** Roles of {@link StaffMe#role()} and {@link StaffItem#role()}. */
    String ROLE_LIBRARIAN = "LIBRARIAN";
    String ROLE_ADMIN = "ADMIN";
    List<String> STAFF_ROLES = List.of(ROLE_LIBRARIAN, ROLE_ADMIN);

    /** Copy statuses of {@link CopyItem#status()}. */
    List<String> COPY_STATUSES = List.of("LENDABLE", "WITHDRAWN", "LOST");

    /** Values of the {@code status} filter of {@link #fines}. */
    List<String> FINE_FILTERS = List.of("UNPAID", "PAID", "ALL");

    /** Member statuses of {@link MemberSummary#status()}, the values {@link #setMemberStatus} takes. */
    List<String> MEMBER_STATUSES = List.of("ACTIVE", "SUSPENDED");

    /** Default page size of {@code GET /api/members}; the server caps {@code size} at 50. */
    int DEFAULT_PAGE_SIZE = 20;

    /** {@code POST /api/staff/login}. A wrong username and a wrong password fail the same way ({@code INVALID_CREDENTIALS}). */
    void login(String username, String password);

    /** The librarian logged in now, or empty before {@link #login} and after {@link #logout}. */
    Optional<StaffSession> currentStaff();

    /** {@code POST /api/auth/logout}: revokes this session's refresh token on the server and forgets the tokens. */
    void logout();

    /**
     * {@code GET /api/staff/me}: who the server says is logged in (the role decides whether the Admin tab shows) and
     * whether the account must change its password first ({@link StaffMe#mustChangePassword()}).
     */
    StaffMe staffMe();

    /**
     * {@code POST /api/staff/reauth { password }}: asks for the password again and replaces the access token with one
     * whose {@code auth_time} is fresh, in the same session. A wrong password fails with {@code INVALID_CREDENTIALS}
     * and counts toward the account lockout. Also what the desk's idle lock uses to check the password.
     */
    void reauth(String password);

    /**
     * {@code POST /api/staff/me/password { currentPassword, newPassword }}: clears {@link StaffMe#mustChangePassword()}
     * and ends the account's other sessions.
     */
    void changeOwnPassword(String currentPassword, String newPassword);

    /**
     * Who to ask for the password when a call fails with {@code 403 STEP_UP_REQUIRED}: the call then runs {@link #reauth}
     * with the answer and is repeated once. Without a prompt (or when it is cancelled) the call fails with that code.
     */
    void setStepUpPrompt(StepUpPrompt prompt);

    /** {@code POST /api/members}; returns the new {@code memberId} and whether the password mail went out. */
    CreatedMember createMember(NewMember member);

    /** First page of {@code GET /api/members?q=}: name, email or phone fragment, or a full 12-digit CCCD. */
    default List<MemberSummary> searchMembers(String q) {
        return searchMembers(q, 0, DEFAULT_PAGE_SIZE).items();
    }

    /** {@code GET /api/members?q=&page=&size=}, page 0-based, size 1..50. */
    Page<MemberSummary> searchMembers(String q, int page, int size);

    /** {@code GET /api/members/{memberId}}: the full record with every card, newest first. Audited on the server. */
    MemberDetail member(String memberId);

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

    /** {@code GET /api/desk/holds}: copies held for a READY reservation and not yet picked up, the hold ending first at the top. */
    List<HoldRow> deskHolds();

    /** {@code GET /api/desk/tickets?status=&memberId=}: the member's tickets of one status (READY or BORROWED). */
    List<Ticket> deskTickets(String memberId, String status);

    /** {@code POST /api/desk/tickets/{ticketId}/hand-over}: the held copy of a READY ticket is lent now. */
    Ticket handOver(String ticketId);

    /**
     * {@code POST /api/desk/tickets/{ticketId}/resolve}: the librarian's decision on a lost or damaged book. {@code outcome}
     * is LOST, DAMAGED_MAJOR, DAMAGED_MINOR or DISMISS; {@code chargeVnd} null takes the suggested amount.
     */
    ResolveResult resolveTicket(String ticketId, String outcome, Long chargeVnd);

    /** {@code POST /api/fines/{fineId}/pay}: records that an unpaid fine was collected at the desk. */
    Fine payFine(String fineId);

    /** {@code GET /api/members/{memberId}/wallet}: balance, fee status and 20 newest transactions (audited on the server). */
    Wallet memberWallet(String memberId);

    /** {@code POST /api/members/{memberId}/wallet/cash-topup { amountVnd }}: cash taken at the desk, 10 000 to 2 000 000 VND. */
    Wallet cashTopup(String memberId, long amountVnd);

    /** {@code PUT /api/members/{memberId}}: edits the profile fields; 409 {@code CONFLICT} for a duplicate email or CCCD. */
    MemberDetail updateMember(String memberId, MemberEdit edit);

    /** {@code PUT /api/members/{memberId}/status}, one of {@link #MEMBER_STATUSES}; suspending ends every session of the member. */
    void setMemberStatus(String memberId, String status);

    // ---- Catalog ----

    /** {@code GET /api/titles?q=&page=&size=}, page 0-based, size 1..50. */
    Page<TitleSummary> searchTitles(String q, int page, int size);

    /** {@code POST /api/titles}; 409 {@code CONFLICT} for a duplicate ISBN. */
    TitleDetail createTitle(TitleInput title);

    /** {@code PUT /api/titles/{titleId}}. */
    TitleDetail updateTitle(String titleId, TitleInput title);

    /** {@code DELETE /api/titles/{titleId}}; 409 {@code CONFLICT} while the title has any copy. */
    void deleteTitle(String titleId);

    /** {@code GET /api/titles/{titleId}/copies}, ordered by barcode. */
    List<CopyItem> titleCopies(String titleId);

    /** {@code POST /api/titles/{titleId}/copies}: a new LENDABLE copy; {@code status} of the input is ignored. */
    CopyItem createCopy(String titleId, CopyInput copy);

    /** {@code PUT /api/copies/{copyId}}: barcode, tag, shelf and status; 409 when not LENDABLE while on loan. */
    CopyItem updateCopy(String copyId, CopyInput copy);

    // ---- Fines and reports ----

    /** {@code GET /api/fines?status=&page=&size=}, {@code status} one of {@link #FINE_FILTERS}, size 1..50. */
    Page<FineEntry> fines(String status, int page, int size);

    /** {@code GET /api/reports/overdue}: open loans past their due date, oldest due first. */
    List<OverdueRow> overdueReport();

    /** {@code GET /api/reports/popular?days=&limit=}: days 1..365, limit 1..100. */
    List<PopularRow> popularReport(int days, int limit);

    /** {@code GET /api/reports/active-members?days=&limit=}: same ranges; members with history off are undercounted. */
    List<ActiveRow> activeMembersReport(int days, int limit);

    /** {@code GET /api/policy}: read-only loan and fee rules. */
    Policy policy();

    // ---- Staff accounts (ADMIN only; a LIBRARIAN gets 403 {@code FORBIDDEN}) ----

    /** {@code GET /api/staff}, ordered by username. */
    List<StaffItem> staff();

    /**
     * {@code POST /api/staff}; 409 {@code CONFLICT} for a duplicate username or email, 400 for a weak password or a bad
     * email. The returned item has {@link StaffItem#emailSent()} set.
     */
    StaffItem createStaff(String username, String email, String password, String role);

    /** {@code PUT /api/staff/{staffId}}; 409 {@code CONFLICT} when the caller demotes or deactivates itself. */
    StaffItem updateStaff(String staffId, String role, boolean active);

    /** {@code POST /api/staff/{staffId}/password}: resets the password and ends that account's sessions. */
    void resetStaffPassword(String staffId, String password);
}
