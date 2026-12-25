package shelftap.desktop.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FakeLibraryApiTest {
    private FakeLibraryApi api;

    @BeforeEach
    void setUp() {
        api = new FakeLibraryApi();
    }

    private void login() {
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
    }

    private static String code(Runnable call) {
        return assertThrows(ApiException.class, call::run).code();
    }

    @Test
    void loginIsRequiredAndFailuresAreIndistinguishable() {
        assertEquals(ApiException.NOT_LOGGED_IN, code(() -> api.searchMembers("")));
        ApiException wrongUser = assertThrows(ApiException.class, () -> api.login("nobody", FakeLibraryApi.LIBRARIAN_PASSWORD));
        ApiException wrongPass = assertThrows(ApiException.class, () -> api.login(FakeLibraryApi.LIBRARIAN_USERNAME, "nope-nope-nope"));
        assertEquals("INVALID_CREDENTIALS", wrongUser.code());
        assertEquals(wrongUser.code(), wrongPass.code());
        assertEquals(wrongUser.getMessage(), wrongPass.getMessage());

        login();
        assertEquals("librarian", api.currentStaff().orElseThrow().username());
        assertEquals("LIBRARIAN", api.currentStaff().orElseThrow().role());
        api.logout();
        assertTrue(api.currentStaff().isEmpty());
        assertEquals(ApiException.NOT_LOGGED_IN, code(() -> api.member(FakeLibraryApi.LIBRARIAN_ID)));
    }

    @Test
    void searchFollowsTheServerRules() {
        login();
        assertEquals(5, api.searchMembers("").size());
        List<MemberSummary> an = api.searchMembers("văn an");
        assertEquals(1, an.size());
        assertEquals("********0101", an.get(0).cccdMasked());
        assertEquals(1, api.searchMembers("079303000102").size());     // full CCCD matches exactly
        assertEquals(0, api.searchMembers("07930300010").size());      // partial CCCD does not
        assertEquals(1, api.searchMembers("0912000104").size());       // phone fragment
        assertEquals(5, api.searchMembers("@shelftap.test").size());   // email fragment

        Page<MemberSummary> p = api.searchMembers("", 1, 2);
        assertEquals(2, p.items().size());
        assertEquals(5, p.total());
        List<String> names = api.searchMembers("").stream().map(MemberSummary::fullName).toList();
        assertEquals(names.stream().sorted().toList(), names);
    }

    @Test
    void registerThenIssueThenUnlock() {
        login();
        CreatedMember created = api.createMember(new NewMember("Hoàng Mai", "mai@x.test", LocalDate.of(2001, 2, 3),
                "079201009999", "0912009999", java.util.List.of(), "initial-password-15"));
        assertTrue(created.emailSent());
        String id = created.memberId();
        MemberDetail d = api.member(id);
        assertTrue(d.mustChangePassword());
        assertEquals("079201009999", d.cccd());
        assertTrue(d.cards().isEmpty());

        IssuedCard first = api.createCard(id);
        assertEquals(16, first.adminKey().length);
        assertTrue(first.cardId().matches("[0-9A-F]{16}"));
        assertArrayEquals(FakeLibraryApi.deriveAdminKey(first.cardId()), first.adminKey());

        api.setCardStatus(first.cardId(), LibraryApi.CARD_BLOCKED);
        byte[] challenge = new byte[16];
        challenge[0] = 7;
        assertArrayEquals(shelftap.desktop.card.ApduCardService.adminResponse(first.adminKey(), challenge),
                api.adminResponse(first.cardId(), challenge));                // blocked cards can be unlocked
        api.setCardStatus(first.cardId(), LibraryApi.CARD_ACTIVE);

        IssuedCard second = api.createCard(id);                              // revokes the first
        assertNotEquals(first.cardId(), second.cardId());
        assertFalse(java.util.Arrays.equals(first.adminKey(), second.adminKey()));
        List<MemberCard> cards = api.member(id).cards();
        assertEquals(second.cardId(), cards.get(0).cardId());
        assertEquals(LibraryApi.CARD_REVOKED, cards.get(1).status());
        assertEquals("CARD_NOT_ACTIVE", code(() -> api.adminResponse(first.cardId(), challenge)));
        assertEquals("CARD_NOT_ACTIVE", code(() -> api.setCardStatus(first.cardId(), LibraryApi.CARD_ACTIVE)));

        assertTrue(api.auditLog().contains("CARD_ADMIN_AUTH " + first.cardId() + " CARD_REVOKED"));
        assertTrue(api.auditLog().contains("MEMBER_VIEW " + id + " OK"));
    }

    @Test
    void validationAndNotFoundUseTheContractCodes() {
        login();
        NewMember badCccd = new NewMember("X", "x@x.test", LocalDate.of(2000, 1, 1), "123", "0912000000", java.util.List.of("STUDENT"), "initial-password-15");
        assertEquals("VALIDATION_FAILED", code(() -> api.createMember(badCccd)));
        NewMember dupEmail = new NewMember("X", "an.nguyen@shelftap.test", LocalDate.of(2000, 1, 1), "079200001234",
                "0912000000", java.util.List.of("STUDENT"), "initial-password-15");
        assertEquals("VALIDATION_FAILED", code(() -> api.createMember(dupEmail)));
        assertEquals("NOT_FOUND", code(() -> api.member("00000000-0000-4000-8000-00000000ffff")));
        assertEquals("VALIDATION_FAILED", code(() -> api.member("not-a-uuid")));
        assertEquals("NOT_FOUND", code(() -> api.adminResponse("FFFFFFFFFFFFFFFF", new byte[16])));
        assertEquals("VALIDATION_FAILED", code(() -> api.adminResponse("XYZ", new byte[16])));
        assertEquals("VALIDATION_FAILED", code(() -> api.adminResponse("FFFFFFFFFFFFFFFF", new byte[15])));
        assertEquals("VALIDATION_FAILED", code(() -> api.setCardStatus("FFFFFFFFFFFFFFFF", "GONE")));
    }

    @Test
    void secretsStayOutOfToString() {
        NewMember m = new NewMember("X", "x@x.test", LocalDate.of(2000, 1, 1), "079200001234", "0912000000", java.util.List.of("STUDENT"), "initial-password-15");
        assertFalse(m.toString().contains("initial-password-15"));
        login();
        IssuedCard c = api.createCard(api.searchMembers("").get(0).memberId());
        assertFalse(c.toString().contains(java.util.HexFormat.of().formatHex(c.adminKey())));
        c.wipe();
        assertArrayEquals(new byte[16], c.adminKey());
    }

    @Test
    void factoryPicksTheFake() {
        System.setProperty("shelftap.api", "fake");
        try {
            assertTrue(LibraryApis.create() instanceof FakeLibraryApi);
        } finally {
            System.clearProperty("shelftap.api");
        }
    }

    // ---- catalog, fines, reports, staff accounts ----

    private void loginAdmin() {
        api.login(FakeLibraryApi.ADMIN_USERNAME, FakeLibraryApi.ADMIN_PASSWORD);
    }

    private static TitleInput titleInput(String isbn) {
        return new TitleInput(isbn, "Sách thử", List.of("Tác giả A"), List.of("Thử"), null);
    }

    @Test
    void staffMeFollowsTheLoggedInAccountAndOnlyAdminGetsAdminEndpoints() {
        assertEquals(ApiException.NOT_LOGGED_IN, code(() -> api.staffMe()));
        login();
        assertEquals("LIBRARIAN", api.staffMe().role());
        assertFalse(api.staffMe().isAdmin());
        assertEquals("FORBIDDEN", code(() -> api.staff()));
        assertEquals("FORBIDDEN", code(() -> api.createStaff("someone", "x@x.test", "a-long-enough-password", "LIBRARIAN")));
        api.logout();
        loginAdmin();
        assertTrue(api.staffMe().isAdmin());
        assertEquals(List.of("admin", "librarian"), api.staff().stream().map(StaffItem::username).toList());
    }

    @Test
    void titleLifecycleWithCopies() {
        login();
        Page<TitleSummary> found = api.searchTitles("nam cao", 0, 20);
        assertEquals(2, found.total()); // Lão Hạc, Chí Phèo (matched by author)
        assertEquals(1, api.searchTitles("9780132350884", 0, 20).total()); // by ISBN

        TitleDetail created = api.createTitle(titleInput("9786049999991"));
        assertEquals(0, created.copiesTotal());
        assertEquals("CONFLICT", code(() -> api.createTitle(titleInput("9786049999991"))));
        assertEquals("VALIDATION_FAILED", code(() -> api.createTitle(
                new TitleInput("1", "x", List.of(), List.of(), null))));

        CopyItem copy = api.createCopy(created.titleId(), new CopyInput("NEW-0001", "0000000000AA04E0", "K9", null));
        assertEquals("LENDABLE", copy.status());
        assertEquals("CONFLICT", code(() -> api.createCopy(created.titleId(), new CopyInput("NEW-0001", null, null, null))));
        assertEquals("CONFLICT", code(() -> api.createCopy(created.titleId(), new CopyInput("NEW-0002", "0000000000AA04E0", null, null))));
        assertEquals("VALIDATION_FAILED", code(() -> api.createCopy(created.titleId(), new CopyInput("NEW-0003", "zz", null, null))));
        assertEquals(1, api.searchTitles("9786049999991", 0, 20).items().get(0).copiesAvailable());

        // the new tag works at the desk at once
        String member = api.searchMembers("Nguyễn Văn An").get(0).memberId();
        api.deskCheckout(member, "0000000000AA04E0");
        assertTrue(api.titleCopies(created.titleId()).get(0).onLoan());
        assertEquals("CONFLICT", code(() -> api.updateCopy(copy.copyId(), new CopyInput("NEW-0001", "0000000000AA04E0", "K9", "WITHDRAWN"))));
        assertEquals("CONFLICT", code(() -> api.deleteTitle(created.titleId())), "a title with a copy cannot be deleted");

        api.deskReturn("0000000000AA04E0");
        CopyItem edited = api.updateCopy(copy.copyId(), new CopyInput("NEW-0001", null, null, "WITHDRAWN"));
        assertEquals(null, edited.tagId());
        assertEquals("WITHDRAWN", edited.status());
        assertEquals("NOT_FOUND", code(() -> api.deskCheckout(member, "0000000000AA04E0")), "cleared tag is gone");

        TitleDetail renamed = api.updateTitle(created.titleId(), new TitleInput("9786049999991", "Tên mới",
                List.of("B"), List.of(), null));
        assertEquals("Tên mới", renamed.title());
        assertEquals("CONFLICT", code(() -> api.updateTitle(created.titleId(), titleInput("9780132350884"))));

        TitleDetail empty = api.createTitle(titleInput("9786049999992"));
        api.deleteTitle(empty.titleId());
        assertEquals("NOT_FOUND", code(() -> api.titleCopies(empty.titleId())));
        assertTrue(api.auditLog().contains("TITLE_CREATE " + created.titleId() + " OK"));
    }

    @Test
    void memberEditChecksDuplicatesAndKeepsTheRest() {
        login();
        MemberDetail an = api.member(api.searchMembers("Nguyễn Văn An").get(0).memberId());
        MemberEdit same = new MemberEdit("Nguyễn Văn An (sửa)", an.email(), an.dateOfBirth(), an.cccd(), "0912999999", java.util.List.of());
        MemberDetail saved = api.updateMember(an.memberId(), same);
        assertEquals("Nguyễn Văn An (sửa)", saved.fullName());
        assertEquals("PUBLIC", saved.memberType());
        assertEquals(an.cards(), saved.cards());

        MemberDetail binh = api.member(api.searchMembers("Trần Thị Bình").get(0).memberId());
        assertEquals("CONFLICT", code(() -> api.updateMember(binh.memberId(),
                new MemberEdit("B", an.email(), binh.dateOfBirth(), binh.cccd(), binh.phone(), java.util.List.of("STUDENT")))));
        assertEquals("CONFLICT", code(() -> api.updateMember(binh.memberId(),
                new MemberEdit("B", binh.email(), binh.dateOfBirth(), an.cccd(), binh.phone(), java.util.List.of("STUDENT")))));
        assertEquals("VALIDATION_FAILED", code(() -> api.updateMember(binh.memberId(),
                new MemberEdit("", binh.email(), binh.dateOfBirth(), binh.cccd(), binh.phone(), java.util.List.of("STUDENT")))));
    }

    @Test
    void suspendedMemberCannotBorrowUntilReactivated() {
        login();
        String an = api.searchMembers("Nguyễn Văn An").get(0).memberId();
        api.setMemberStatus(an, "SUSPENDED");
        assertEquals("SUSPENDED", api.member(an).status());
        assertEquals("FORBIDDEN", code(() -> api.deskCheckout(an, "00000000000104E0")));
        api.setMemberStatus(an, "ACTIVE");
        assertEquals("ACTIVE", api.searchMembers("Nguyễn Văn An").get(0).status());
        api.deskCheckout(an, "00000000000104E0");
        assertEquals("VALIDATION_FAILED", code(() -> api.setMemberStatus(an, "GONE")));
        assertEquals("NOT_FOUND", code(() -> api.setMemberStatus("00000000-0000-4000-8000-0000000000ff", "ACTIVE")));
    }

    @Test
    void finesListFiltersAndPages() {
        login();
        Page<FineEntry> unpaid = api.fines("UNPAID", 0, 20);
        assertEquals(1, unpaid.total()); // the seeded 5 000 đ fine of Võ Minh Đức
        FineEntry first = unpaid.items().get(0);
        assertEquals("Võ Minh Đức", first.fullName());
        assertTrue(first.isUnpaid());
        assertEquals(1, api.fines("PAID", 0, 20).total());
        assertEquals(2, api.fines("ALL", 0, 20).total());
        assertTrue(api.fines("ALL", 0, 20).items().get(0).isUnpaid(), "unpaid first");
        assertEquals(1, api.fines("ALL", 1, 1).items().size());
        assertEquals("VALIDATION_FAILED", code(() -> api.fines("NOPE", 0, 20)));

        api.payFine(first.fineId());
        assertEquals(0, api.fines("UNPAID", 0, 20).total());
        assertEquals(2, api.fines("PAID", 0, 20).total());
    }

    @Test
    void reportsListOverduePopularAndActive() {
        login();
        List<OverdueRow> overdue = api.overdueReport();
        assertEquals(1, overdue.size());
        assertEquals("Lê Hoàng Cường", overdue.get(0).fullName());
        assertEquals(6, overdue.get(0).daysOverdue());

        List<PopularRow> popular = api.popularReport(30, 10);
        assertEquals("Clean Code", popular.get(0).title()); // 4 loans in the seed
        assertEquals(1, api.popularReport(30, 1).size());
        assertTrue(api.popularReport(11, 100).stream().noneMatch(r -> r.title().equals("Truyện Kiều")),
                "the 25-day-old loan is outside an 11-day window");

        List<ActiveRow> active = api.activeMembersReport(30, 20);
        assertEquals("Nguyễn Văn An", active.get(0).fullName());
        assertEquals("VALIDATION_FAILED", code(() -> api.popularReport(0, 10)));
        assertEquals("VALIDATION_FAILED", code(() -> api.popularReport(366, 10)));
        assertEquals("VALIDATION_FAILED", code(() -> api.activeMembersReport(30, 101)));
    }

    @Test
    void resettingYourOwnPasswordEndsYourOwnSession() {
        loginAdmin();
        String self = api.staffMe().staffId();
        api.resetStaffPassword(self, "a-brand-new-long-password");
        assertTrue(api.currentStaff().isEmpty());
        assertEquals(ApiException.NOT_LOGGED_IN, code(() -> api.staff()));
        api.login(FakeLibraryApi.ADMIN_USERNAME, "a-brand-new-long-password");
    }

    @Test
    void policyIsReadOnlyAndMatchesTheFakeRules() {
        login();
        Policy p = api.policy();
        assertEquals(14, p.loanDays());
        assertEquals(5, p.maxLoans());
        assertEquals(1, p.maxRenewals());
        assertEquals(50_000L, p.annualFeeVnd().get("STUDENT"));
    }

    @Test
    void staffAccountAdministration() {
        loginAdmin();
        StaffItem created = api.createStaff("newlib", "x@x.test", "a-long-enough-password", "LIBRARIAN");
        assertTrue(created.active());
        assertEquals("CONFLICT", code(() -> api.createStaff("NEWLIB", "x@x.test", "a-long-enough-password", "LIBRARIAN")));
        assertEquals("VALIDATION_FAILED", code(() -> api.createStaff("short", "x@x.test", "tooshrt", "LIBRARIAN")));
        assertEquals("VALIDATION_FAILED", code(() -> api.createStaff("someone", "x@x.test", "a-long-enough-password", "ROOT")));

        // the new account can log in, a reset changes its password, a deactivated one cannot
        api.logout();
        api.login("newlib", "a-long-enough-password");
        assertEquals("LIBRARIAN", api.currentStaff().orElseThrow().role());
        api.logout();
        loginAdmin();
        api.resetStaffPassword(created.staffId(), "another-long-password");
        api.logout();
        assertEquals("INVALID_CREDENTIALS", code(() -> api.login("newlib", "a-long-enough-password")));
        api.login("newlib", "another-long-password");
        api.logout();
        loginAdmin();
        assertFalse(api.updateStaff(created.staffId(), "LIBRARIAN", false).active());
        api.logout();
        assertEquals("INVALID_CREDENTIALS", code(() -> api.login("newlib", "another-long-password")));

        loginAdmin();
        assertEquals("VALIDATION_FAILED", code(() -> api.createStaff("has space", "x@x.test", "a-long-enough-password", "LIBRARIAN")));
        assertEquals("VALIDATION_FAILED", code(() -> api.createTitle(
                new TitleInput("123", "x", List.of("A"), List.of(), null))), "isbn rule");
        String self = api.staffMe().staffId();
        assertEquals("CONFLICT", code(() -> api.updateStaff(self, "ADMIN", false)), "no self-lockout");
        assertEquals("CONFLICT", code(() -> api.updateStaff(self, "LIBRARIAN", true)), "no self-demotion");
        assertEquals("NOT_FOUND", code(() -> api.updateStaff("00000000-0000-4000-8000-0000000000ff", "ADMIN", true)));
    }

    @Test
    void staffCreationNeedsAnEmailAndReportsWhetherItWasMailed() {
        loginAdmin();
        StaffItem ok = api.createStaff("mail.one", "Mail.One@x.test", "a-long-enough-password", "LIBRARIAN");
        assertEquals("mail.one@x.test", ok.email());
        assertTrue(ok.emailSent());
        assertEquals("VALIDATION_FAILED", code(() -> api.createStaff("mail.two", " ", "a-long-enough-password", "LIBRARIAN")));
        assertEquals("VALIDATION_FAILED", code(() -> api.createStaff("mail.two", "nope", "a-long-enough-password", "LIBRARIAN")));
        assertEquals("CONFLICT", code(() -> api.createStaff("mail.two", "MAIL.one@x.test", "a-long-enough-password", "LIBRARIAN")),
                "staff email is unique, case-insensitive");

        api.setMailFails(true);
        StaffItem unsent = api.createStaff("mail.three", "three@x.test", "a-long-enough-password", "LIBRARIAN");
        assertFalse(unsent.emailSent(), "a failed mail is a result, not an error");
        assertFalse(api.staff().stream().anyMatch(StaffItem::emailSent), "only the create answer carries emailSent");
        assertEquals("three@x.test", api.staff().stream().filter(s -> s.username().equals("mail.three")).findFirst().orElseThrow().email());
    }

    @Test
    void memberCreationReportsMailFailure() {
        login();
        api.setMailFails(true);
        CreatedMember created = api.createMember(new NewMember("Hoàng Mai", "mai2@x.test", LocalDate.of(2001, 2, 3),
                "079201009998", "0912009998", java.util.List.of(), "initial-password-15"));
        assertFalse(created.emailSent());
        assertTrue(api.member(created.memberId()).identityVerified(), "a desk-created member is identified");
    }

    @Test
    void selfRegisteredMemberHasNoProfileUntilTheDeskEditsIt() {
        login();
        MemberSummary added = api.addSelfRegisteredMember("Bạn Đọc Mới", "new.reader@x.test");
        assertFalse(added.identityVerified());
        assertEquals(null, added.cccdMasked());

        MemberSummary found = api.searchMembers("new.reader").get(0);
        assertEquals(null, found.cccdMasked());
        assertFalse(found.identityVerified());
        assertTrue(api.searchMembers("").size() > 1, "listing everyone works with null fields");

        MemberDetail d = api.member(found.memberId());
        assertEquals(null, d.dateOfBirth());
        assertEquals(null, d.cccd());
        assertEquals(null, d.phone());
        assertFalse(d.identityVerified());

        MemberDetail edited = api.updateMember(d.memberId(), new MemberEdit("Bạn Đọc Mới", "new.reader@x.test",
                LocalDate.of(2000, 1, 2), "079200777777", "0912777777", java.util.List.of()));
        assertTrue(edited.identityVerified());
        assertEquals("********7777", api.searchMembers("079200777777").get(0).cccdMasked());
    }
    private MemberDetail memberByName(String name) {
        return api.member(api.searchMembers(name).get(0).memberId());
    }

    @Test
    void bothDiscountsSurviveAnUnrelatedMemberEdit() {
        login();
        MemberDetail an = memberByName("Nguyễn Văn An");
        api.updateMember(an.memberId(), new MemberEdit(an.fullName(), an.email(), an.dateOfBirth(), an.cccd(), an.phone(),
                java.util.List.of("STUDENT", "STAFF")));
        MemberDetail both = api.member(an.memberId());
        MemberDetail edited = api.updateMember(both.memberId(), new MemberEdit(both.fullName(), both.email(),
                both.dateOfBirth(), both.cccd(), "0912777000", both.discounts()));
        assertEquals(java.util.List.of("STAFF", "STUDENT"), edited.discounts());
        assertEquals("STAFF", edited.memberType(), "the card byte takes the biggest discount");
        assertEquals(0, api.memberWallet(an.memberId()).annualFeeVnd(), "the bigger discount counts, they never add up");
    }

    @Test
    void aReadyTicketIsHandedOverAndKeepsItsCode() {
        login();
        String memberId = memberByName("Nguyễn Văn An").memberId();
        String titleId = api.searchTitles("Số đỏ", 0, 1).items().get(0).titleId();
        String code = api.addReadyReservation(memberId, titleId);
        assertEquals(1, api.searchTitles("Số đỏ", 0, 1).items().get(0).copiesAvailable(), "one of two is held");
        assertEquals(1, api.deskHolds().size());

        Ticket ready = api.deskTickets(memberId, "READY").get(0);
        assertEquals(code, ready.code());
        Ticket lent = api.handOver(ready.ticketId());

        assertEquals("BORROWED", lent.status());
        assertEquals(code, lent.code());
        assertEquals(code, api.memberLoans(memberId).get(0).ticketCode());
        assertTrue(api.deskTickets(memberId, "READY").isEmpty());
        assertEquals("CONFLICT", code(() -> api.handOver(ready.ticketId())));
    }

    @Test
    void resolveChargesOnceAndAFoundCopyVoidsOrRefundsTheCharge() {
        login();
        String memberId = memberByName("Nguyễn Văn An").memberId();
        Loan loan = api.deskCheckout(memberId, "00000000000104E0");
        api.addReport(loan.loanId(), "LOST", "MEMBER");
        Ticket ticket = api.deskTickets(memberId, "BORROWED").get(0);
        assertEquals("LOST", ticket.report().kind());
        assertEquals(new Ticket.Charges(150_000, 150_000, 45_000), ticket.charges());
        assertFalse(api.memberLoans(memberId).get(0).renewable());

        ResolveResult r = api.resolveTicket(ticket.ticketId(), "LOST", null);

        assertEquals(150_000, r.charge().amountVnd());
        assertEquals("LOST", r.charge().kind());
        assertEquals("LOST", r.ticket().status());
        assertEquals("CONFLICT", code(() -> api.resolveTicket(ticket.ticketId(), "LOST", null)));
        assertEquals(1, api.memberFines(memberId).size());

        // Paid at the desk, then the book turns up: the money goes back to the balance, once.
        api.payFine(r.charge().fineId());
        long before = api.balanceOf(memberId);
        CopyInput back = new CopyInput("SHELF-0001", "00000000000104E0", "K1-B", "LENDABLE");
        api.updateCopy(loan.copyId(), back);
        api.updateCopy(loan.copyId(), back);
        assertEquals(before + 150_000, api.balanceOf(memberId));
        assertEquals(WalletTx.CHARGE_REFUND, api.memberWallet(memberId).transactions().get(0).kind());
    }

    @Test
    void minorDamageKeepsTheCopyLendableAndDismissOnlyClosesTheReport() {
        login();
        String memberId = memberByName("Nguyễn Văn An").memberId();
        Loan loan = api.deskCheckout(memberId, "00000000000104E0");
        api.addReport(loan.loanId(), "DAMAGED", "MEMBER");
        String ticketId = api.deskTickets(memberId, "BORROWED").get(0).ticketId();

        assertNull(api.resolveTicket(ticketId, "DISMISS", null).charge());
        assertNull(api.deskTickets(memberId, "BORROWED").get(0).report());

        ResolveResult r = api.resolveTicket(ticketId, "DAMAGED_MINOR", 20_000L);
        assertEquals(20_000, r.charge().amountVnd());
        assertEquals("DAMAGED", r.charge().kind());
        assertEquals("Truyện Kiều", api.deskCheckout(memberByName("Trần Thị Bình").memberId(), "00000000000104E0").title());
    }

}
