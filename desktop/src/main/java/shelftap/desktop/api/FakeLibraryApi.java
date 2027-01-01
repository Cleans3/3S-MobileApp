package shelftap.desktop.api;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * In-memory {@link LibraryApi} for UI work and tests, following the server's rules in {@code server/API.md}: staff
 * login required, search semantics, card issue revoking the member's other live cards, C4 admin responses only for
 * ACTIVE or BLOCKED cards, circulation and fine policy, and the same error codes. Admin keys are derived like the
 * server's (HMAC-SHA256 over {@code "ShelfTap-admin" ‖ cardId}) from a fixed fake master key, so they are deterministic.
 *
 * <p>Seeded with librarian {@value #LIBRARIAN_USERNAME} / {@value #LIBRARIAN_PASSWORD}, the dev profile's sample
 * members (no cards), and the 24 dev catalog copies from {@code V100__dev_catalog.sql}. Thread-safe.
 */
public final class FakeLibraryApi implements LibraryApi {
    public static final String LIBRARIAN_USERNAME = "librarian";
    /** Fake only; the real dev server takes its librarian password from {@code SHELFTAP_DEV_LIBRARIAN_PASSWORD}. */
    public static final String LIBRARIAN_PASSWORD = "fake-librarian-pass";
    public static final String LIBRARIAN_ID = "00000000-0000-4000-8000-000000000001";
    /** Fake only: role ADMIN (forgotten-PIN reset), same password as the librarian, like the dev seed's default. */
    public static final String ADMIN_USERNAME = "admin";
    public static final String ADMIN_ID = "00000000-0000-4000-8000-000000000002";

    private static final int LOAN_DAYS = 14;
    private static final int MAX_LOANS = 5;
    private static final int MAX_RENEWALS = 1;
    private static final int FINE_PER_DAY_VND = 1000;
    private static final Duration PICKUP_WINDOW = Duration.ofMinutes(30);
    private static final Duration LOST_AFTER = Duration.ofDays(30);
    /** {@code shelftap.fees.annual.*} of the server. */
    private static final Map<String, Long> ANNUAL_FEE_VND = Map.of("STUDENT", 50_000L, "STAFF", 0L, "PUBLIC", 100_000L);
    public static final long MIN_TOPUP_VND = 10_000;
    public static final long MAX_TOPUP_VND = 2_000_000;
    private static final Duration TOPUP_VALID = Duration.ofMinutes(10);
    private static final int WALLET_TX_SHOWN = 20;
    private static final byte[] FAKE_MASTER = "ShelfTap fake master key, not secret".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern HEX_16 = Pattern.compile("[0-9A-F]{16}");
    private static final Pattern CCCD = Pattern.compile("\\d{12}");
    private static final Pattern PHONE = Pattern.compile("\\+?\\d{8,15}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final class Member {
        String id;
        String fullName;
        String email;
        LocalDate dateOfBirth;
        String cccd;
        String phone;
        String memberType;
        String status = "ACTIVE";
        boolean mustChangePassword = true;
        boolean historyEnabled = true;
        Instant createdAt;
        long balanceVnd;
        LocalDate feePaidUntil;
        final List<WalletTx> walletTx = new ArrayList<>(); // oldest first
    }

    private static final class TopupRow {
        String topupId;
        String memberId;
        long amountVnd;
        Instant expiresAt;
        Instant paidAt;
    }

    private static final class Card {
        String cardId;
        String memberId;
        String status = CARD_ACTIVE;
        Instant issuedAt;
        BigInteger modulus;
        BigInteger exponent;
    }

    private static final class Copy {
        long depositVnd;
        long priceVnd;
        String copyId;
        String titleId;
        String title;
        String barcode;
        String tagId;
        boolean lendable;
        String shelf = "K1";
        String outOfService = "WITHDRAWN"; // status shown when not lendable
    }

    private static final class TitleRow {
        String titleId;
        String isbn;
        String title;
        List<String> authors;
        List<String> subjects = List.of();
        long depositVnd;
        long priceVnd;
    }

    private static final class LoanRow {
        String status = Loan.BORROWED;
        long depositVnd;
        Instant expiresAt;
        String loanId;
        Copy copy;
        String memberId;
        Instant outAt;
        Instant dueAt;
        Instant returnedAt;
        int renewals;
    }

    private static final class FineRow {
        String fineId;
        String loanId;
        String memberId;
        int amountVnd;
        Instant assessedAt;
        Instant paidAt;
    }

    private static final class PendingChallenge {
        final String cardId;
        final byte[] nonce;
        final Instant expiresAt;
        boolean used;

        PendingChallenge(String cardId, byte[] nonce, Instant expiresAt) {
            this.cardId = cardId;
            this.nonce = nonce;
            this.expiresAt = expiresAt;
        }
    }

    private static final class StaffRow {
        String id;
        String username;
        String password;
        String role;
        boolean active = true;
        Instant createdAt;
    }

    private final Map<String, StaffRow> staff = new LinkedHashMap<>();
    private final Clock clock;
    private final Map<String, Member> members = new LinkedHashMap<>();
    private final Map<String, Card> cards = new LinkedHashMap<>();
    private final Map<String, Copy> copiesByTag = new LinkedHashMap<>();
    private final Map<String, LoanRow> loans = new LinkedHashMap<>();
    private final Map<String, FineRow> fines = new LinkedHashMap<>();
    private final Map<String, TopupRow> topups = new LinkedHashMap<>();
    private final List<PendingChallenge> challenges = new ArrayList<>();
    private final List<String> audit = new ArrayList<>();
    private final Map<String, TitleRow> titles = new LinkedHashMap<>();
    private LoanTerms terms = new LoanTerms(LOAN_DAYS, MAX_LOANS, MAX_RENEWALS, FINE_PER_DAY_VND);
    private long nextCard = 1;
    private long nextMember = 1;
    private StaffSession session;

    public FakeLibraryApi() {
        this(Clock.systemUTC());
    }

    public FakeLibraryApi(Clock clock) {
        this.clock = clock;
        addStaff(LIBRARIAN_ID, LIBRARIAN_USERNAME, LIBRARIAN_PASSWORD, ROLE_LIBRARIAN);
        addStaff(ADMIN_ID, ADMIN_USERNAME, LIBRARIAN_PASSWORD, ROLE_ADMIN);
        seed("Nguyễn Văn An", "an.nguyen@shelftap.test", LocalDate.of(2004, 5, 17), "079204000101", "0912000101", "STUDENT");
        seed("Trần Thị Bình", "binh.tran@shelftap.test", LocalDate.of(2003, 9, 2), "079303000102", "0912000102", "STUDENT");
        seed("Lê Hoàng Cường", "cuong.le@shelftap.test", LocalDate.of(1985, 11, 20), "001085000103", "0912000103", "STAFF");
        seed("Phạm Thu Dung", "dung.pham@shelftap.test", LocalDate.of(1992, 3, 8), "031192000104", "0912000104", "PUBLIC");
        Member duc = seed("Võ Minh Đức", "duc.vo@shelftap.test", LocalDate.of(2005, 1, 25), "048205000105", "0912000105", "STUDENT");
        seedCatalog();
        // Wallet demo state: An has 20 000 đ (like the dev server's member), Dung's annual fee is already overdue with no
        // balance, so the UI can show MEMBERSHIP_FEE_DUE, then a top-up that pays the fee automatically.
        Member an = members.values().iterator().next();
        credit(an, 20_000, WalletTx.TOPUP_CASH, null);
        Member dung = members.values().stream().filter(m -> m.fullName.startsWith("Phạm")).findFirst().orElseThrow();
        dung.feePaidUntil = LocalDate.now(clock).minusDays(1);
        // One unpaid fine on a demo member so the UI can demonstrate fine payment and UNPAID_FINE blocking in fake mode.
        addUnpaidFine(duc.id, 5000);
    }

    private Member seed(String name, String email, LocalDate dob, String cccd, String phone, String type) {
        Member m = newMember(name, email, dob, cccd, phone, type);
        m.mustChangePassword = false;
        return m;
    }

    private void seedCatalog() {
        seedCopy(1, 1, "Truyện Kiều", true);
        seedCopy(2, 1, "Truyện Kiều", true);
        seedCopy(3, 2, "Dế Mèn phiêu lưu ký", true);
        seedCopy(4, 2, "Dế Mèn phiêu lưu ký", true);
        seedCopy(5, 2, "Dế Mèn phiêu lưu ký", true);
        seedCopy(6, 3, "Số đỏ", true);
        seedCopy(7, 3, "Số đỏ", true);
        seedCopy(8, 4, "Tắt đèn", true);
        seedCopy(9, 5, "Lão Hạc", true);
        seedCopy(10, 6, "Chí Phèo", true);
        seedCopy(11, 6, "Chí Phèo", false); // WITHDRAWN in V100__dev_catalog.sql
        seedCopy(12, 7, "Clean Code", true);
        seedCopy(13, 7, "Clean Code", true);
        seedCopy(14, 7, "Clean Code", true);
        seedCopy(15, 8, "Introduction to Algorithms", true);
        seedCopy(16, 8, "Introduction to Algorithms", true);
        seedCopy(17, 9, "The Pragmatic Programmer", true);
        seedCopy(18, 10, "Designing Data-Intensive Applications", true);
        seedCopy(19, 10, "Designing Data-Intensive Applications", true);
        seedCopy(20, 11, "Java Card Technology for Smart Cards", true);
        seedCopy(21, 12, "Applied Cryptography", true);
        seedCopy(22, 12, "Applied Cryptography", true);
        seedCopy(23, 13, "Android Programming: The Big Nerd Ranch Guide", true);
        seedCopy(24, 13, "Android Programming: The Big Nerd Ranch Guide", true);
    }

    private void seedCopy(int n, int titleNum, String title, boolean lendable) {
        Copy c = new Copy();
        c.copyId = String.format("20000000-0000-0000-0000-%012x", n);
        c.titleId = String.format("10000000-0000-0000-0000-%012x", titleNum);
        c.title = title;
        c.depositVnd = titleNum >= 7 ? 100_000 : 50_000; // db/dev/V101__dev_deposits.sql
        c.priceVnd = titleNum >= 7 ? 400_000 : 150_000;
        c.barcode = String.format("SHELF-%04d", n);
        c.tagId = String.format("0000000000%02X04E0", n);
        c.lendable = lendable;
        copiesByTag.put(c.tagId, c);
        titles.computeIfAbsent(c.titleId, id -> {
            TitleRow t = new TitleRow();
            t.titleId = id;
            t.isbn = String.format("978-%09d", titleNum);
            t.title = title;
            t.authors = List.of("Tác giả mẫu");
            t.depositVnd = c.depositVnd;
            t.priceVnd = c.priceVnd;
            return t;
        });
    }

    private Member newMember(String name, String email, LocalDate dob, String cccd, String phone, String type) {
        Member m = new Member();
        m.id = new UUID(0x5EED_0000_0000_4000L, 0x8000_0000_0000_0000L | nextMember++).toString();
        m.fullName = name;
        m.email = email;
        m.dateOfBirth = dob;
        m.cccd = cccd;
        m.phone = phone;
        m.memberType = type;
        m.createdAt = clock.instant();
        // First year is paid at desk registration (API.md): fee_paid_until = created_at + 1 year.
        m.feePaidUntil = LocalDate.ofInstant(m.createdAt, clock.getZone()).plusYears(1);
        members.put(m.id, m);
        return m;
    }

    // ---- Management ----

    @Override
    public synchronized List<CatalogTitle> catalogTitles(String query) {
        requireLogin();
        String q = query.strip().toLowerCase(Locale.ROOT);
        return titles.values().stream()
                .filter(t -> (t.title + " " + t.isbn + " " + String.join(" ", t.authors)).toLowerCase(Locale.ROOT).contains(q))
                .sorted(Comparator.comparing((TitleRow t) -> t.title)).map(this::toTitle).toList();
    }

    @Override
    public synchronized CatalogTitle addTitle(TitleDraft d) {
        requireLogin();
        TitleRow t = new TitleRow();
        t.titleId = UUID.randomUUID().toString();
        apply(t, d);
        titles.put(t.titleId, t);
        audit.add("CATALOG_TITLE_ADD " + t.titleId + " OK");
        return toTitle(t);
    }

    @Override
    public synchronized CatalogTitle editTitle(String titleId, TitleDraft d) {
        requireLogin();
        TitleRow t = title(titleId);
        apply(t, d);
        copiesByTag.values().stream().filter(c -> c.titleId.equals(t.titleId)).forEach(c -> {
            c.title = t.title;
            c.depositVnd = t.depositVnd;
            c.priceVnd = t.priceVnd;
        });
        audit.add("CATALOG_TITLE_EDIT " + t.titleId + " OK");
        return toTitle(t);
    }

    @Override
    public synchronized List<CatalogCopy> copies(String titleId) {
        requireLogin();
        TitleRow t = title(titleId);
        return copiesByTag.values().stream().filter(c -> c.titleId.equals(t.titleId))
                .sorted(Comparator.comparing((Copy c) -> c.barcode)).map(this::toCopy).toList();
    }

    @Override
    public synchronized CatalogCopy addCopy(String titleId, String barcode, String shelf) {
        requireLogin();
        TitleRow t = title(titleId);
        if (barcode == null || !barcode.matches("[A-Za-z0-9-]{3,40}")) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        String code = barcode.toUpperCase(Locale.ROOT);
        if (copiesByTag.values().stream().anyMatch(c -> c.barcode.equals(code))) {
            throw new ApiException(409, "CONFLICT");
        }
        byte[] random = new byte[6];
        RANDOM.nextBytes(random);
        Copy c = new Copy();
        c.copyId = UUID.randomUUID().toString();
        c.titleId = t.titleId;
        c.title = t.title;
        c.depositVnd = t.depositVnd;
        c.priceVnd = t.priceVnd;
        c.barcode = code;
        c.tagId = java.util.HexFormat.of().withUpperCase().formatHex(random) + "04E0";
        c.shelf = shelf;
        c.lendable = true;
        copiesByTag.put(c.tagId, c);
        audit.add("CATALOG_COPY_ADD " + c.copyId + " OK");
        return toCopy(c);
    }

    @Override
    public synchronized CatalogCopy editCopy(String copyId, String shelf, String status) {
        requireLogin();
        Copy c = copiesByTag.values().stream().filter(x -> x.copyId.equals(copyId)).findFirst()
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND"));
        if (!List.of("LENDABLE", "WITHDRAWN", "LOST").contains(status)) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        if (!"LENDABLE".equals(status) && onLoan(c)) {
            throw new ApiException(409, "CONFLICT");
        }
        c.shelf = shelf;
        c.lendable = "LENDABLE".equals(status);
        c.outOfService = c.lendable ? c.outOfService : status;
        audit.add("CATALOG_COPY_EDIT " + c.copyId + " " + status);
        return toCopy(c);
    }

    @Override
    public synchronized List<OverdueRow> overdueReport() {
        requireLogin();
        Instant now = clock.instant();
        return loans.values().stream()
                .filter(l -> Loan.BORROWED.equals(l.status) && l.returnedAt == null && l.memberId != null && l.dueAt.isBefore(now))
                .sorted(Comparator.comparing((LoanRow l) -> l.dueAt))
                .map(l -> {
                    long days = (Duration.between(l.dueAt, now).toSeconds() + 86_399) / 86_400;
                    return new OverdueRow(l.loanId, l.memberId, members.get(l.memberId).fullName, l.copy.title,
                            l.copy.barcode, l.dueAt, days, days * terms.finePerDayVnd());
                }).toList();
    }

    @Override
    public synchronized List<ManagementApi.FineRow> fineReport(boolean unpaidOnly) {
        requireLogin();
        return fines.values().stream().filter(f -> !unpaidOnly || f.paidAt == null)
                .sorted(Comparator.comparing((FineRow f) -> f.assessedAt).reversed())
                .map(f -> new ManagementApi.FineRow(f.fineId, f.memberId, members.get(f.memberId).fullName, f.amountVnd,
                        f.assessedAt, f.paidAt))
                .toList();
    }

    @Override
    public synchronized List<TitleCount> popularTitles(int days) {
        requireLogin();
        return counted(days, l -> l.copy.titleId).entrySet().stream()
                .map(e -> new TitleCount(e.getKey(), titles.get(e.getKey()).title, e.getValue()))
                .sorted(Comparator.comparingLong(TitleCount::loans).reversed().thenComparing(TitleCount::title))
                .limit(20).toList();
    }

    @Override
    public synchronized List<MemberCount> activeMembers(int days) {
        requireLogin();
        return counted(days, l -> l.memberId != null && members.get(l.memberId).historyEnabled ? l.memberId : null)
                .entrySet().stream()
                .map(e -> new MemberCount(e.getKey(), members.get(e.getKey()).fullName, e.getValue()))
                .sorted(Comparator.comparingLong(MemberCount::loans).reversed().thenComparing(MemberCount::fullName))
                .limit(20).toList();
    }

    private Map<String, Long> counted(int days, java.util.function.Function<LoanRow, String> key) {
        if (days < 1 || days > 365) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Instant since = clock.instant().minus(Duration.ofDays(days));
        Map<String, Long> counts = new LinkedHashMap<>();
        for (LoanRow l : loans.values()) {
            boolean handedOver = !Loan.PENDING.equals(l.status) && !"CANCELLED".equals(l.status);
            String k = handedOver && !l.outAt.isBefore(since) ? key.apply(l) : null;
            if (k != null) {
                counts.merge(k, 1L, Long::sum);
            }
        }
        return counts;
    }

    @Override
    public synchronized LoanTerms loanTerms() {
        requireAdmin();
        return terms;
    }

    @Override
    public synchronized LoanTerms saveLoanTerms(LoanTerms t) {
        requireAdmin();
        if (t.days() < 1 || t.days() > 365 || t.maxLoans() < 1 || t.maxLoans() > 50 || t.maxRenewals() < 0
                || t.maxRenewals() > 10 || t.finePerDayVnd() < 0 || t.finePerDayVnd() > 1_000_000) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        terms = t;
        audit.add("POLICY_UPDATE loan OK");
        return t;
    }

    @Override
    public synchronized List<CardRow> allCards() {
        requireAdmin();
        return cards.values().stream()
                .sorted(Comparator.comparing((Card c) -> c.issuedAt).reversed())
                .map(c -> new CardRow(c.cardId, c.memberId, members.get(c.memberId).fullName, c.status, c.modulus != null,
                        c.issuedAt))
                .toList();
    }

    @Override
    public synchronized List<AuditRow> recentAudit(int limit) {
        requireAdmin();
        List<AuditRow> rows = new ArrayList<>();
        for (int i = audit.size() - 1; i >= 0 && rows.size() < limit; i--) {
            String[] p = audit.get(i).split(" ", 3);
            rows.add(new AuditRow(i + 1, null, "", "", p[0], p.length > 1 ? p[1] : "", p.length > 2 ? p[2] : ""));
        }
        return rows;
    }

    @Override
    public synchronized List<ShelfBook> shelfBooks() {
        return copiesByTag.values().stream().sorted(Comparator.comparing((Copy c) -> c.barcode))
                .map(c -> new ShelfBook(c.tagId, c.barcode, c.title, c.lendable ? "LENDABLE" : c.outOfService)).toList();
    }

    private TitleRow title(String titleId) {
        TitleRow t = titles.get(uuid(titleId));
        if (t == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        return t;
    }

    private void apply(TitleRow t, TitleDraft d) {
        if (d.isbn() == null || !d.isbn().matches("[0-9Xx-]{10,17}") || d.title() == null || d.title().isBlank()
                || d.authors().isEmpty() || d.depositVnd() < 0 || d.priceVnd() < 0) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        if (titles.values().stream().anyMatch(o -> o != t && o.isbn.equals(d.isbn()))) {
            throw new ApiException(409, "CONFLICT");
        }
        t.isbn = d.isbn();
        t.title = d.title().strip();
        t.authors = List.copyOf(d.authors());
        t.subjects = List.copyOf(d.subjects());
        t.depositVnd = d.depositVnd();
        t.priceVnd = d.priceVnd();
    }

    private boolean onLoan(Copy c) {
        return loans.values().stream().anyMatch(l -> l.copy == c && l.returnedAt == null);
    }

    private CatalogTitle toTitle(TitleRow t) {
        List<Copy> own = copiesByTag.values().stream().filter(c -> c.titleId.equals(t.titleId)).toList();
        int available = (int) own.stream().filter(c -> c.lendable && !onLoan(c)).count();
        return new CatalogTitle(t.titleId, t.isbn, t.title, t.authors, t.subjects, t.depositVnd, t.priceVnd,
                own.size(), available);
    }

    private CatalogCopy toCopy(Copy c) {
        return new CatalogCopy(c.copyId, c.barcode, c.tagId, c.shelf, c.lendable ? "LENDABLE" : c.outOfService, onLoan(c));
    }

    // ---- Staff accounts (ADMIN) ----

    @Override
    public synchronized List<StaffAccount> staffAccounts() {
        requireAdmin();
        return staff.values().stream().sorted(Comparator.comparing((StaffRow x) -> x.username.toLowerCase(Locale.ROOT)))
                .map(FakeLibraryApi::toAccount).toList();
    }

    @Override
    public synchronized StaffAccount createStaff(String username, String password) {
        requireAdmin();
        if (username == null || !username.matches("[A-Za-z0-9._-]{3,50}") || !goodPassword(password)) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        if (staff.values().stream().anyMatch(x -> x.username.equalsIgnoreCase(username))) {
            throw new ApiException(409, "CONFLICT");
        }
        StaffRow row = addStaff(UUID.randomUUID().toString(), username, password, ROLE_LIBRARIAN);
        audit.add("STAFF_CREATE " + row.id + " OK");
        return toAccount(row);
    }

    @Override
    public synchronized StaffAccount updateStaff(String staffId, Boolean active, String password) {
        requireAdmin();
        StaffRow row = staff.get(uuid(staffId));
        if (row == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (!ROLE_LIBRARIAN.equals(row.role)) {
            throw new ApiException(403, "FORBIDDEN");
        }
        if ((active == null && password == null) || (password != null && !goodPassword(password))) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        if (active != null) {
            row.active = active;
        }
        if (password != null) {
            row.password = password;
        }
        audit.add("STAFF_UPDATE " + row.id + " OK");
        return toAccount(row);
    }

    private static boolean goodPassword(String password) {
        return password != null && password.length() >= 10 && password.length() <= 128;
    }

    private StaffRow addStaff(String id, String username, String password, String role) {
        StaffRow row = new StaffRow();
        row.id = id;
        row.username = username;
        row.password = password;
        row.role = role;
        row.createdAt = clock.instant();
        staff.put(id, row);
        return row;
    }

    private static StaffAccount toAccount(StaffRow x) {
        return new StaffAccount(x.id, x.username, x.role, x.active, x.createdAt);
    }

    private void requireAdmin() {
        requireLogin();
        if (!ROLE_ADMIN.equals(session.role())) {
            throw new ApiException(403, "FORBIDDEN");
        }
    }

    // ---- Auth ----

    @Override
    public synchronized void login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            throw new ApiException(401, "INVALID_CREDENTIALS"); // same as HttpLibraryApi: never says which field
        }
        String user = username.strip();
        StaffRow account = staff.values().stream().filter(x -> x.username.equalsIgnoreCase(user.strip())).findFirst().orElse(null);
        if (account == null || !account.active || !account.password.equals(password)) {
            throw new ApiException(401, "INVALID_CREDENTIALS");
        }
        session = new StaffSession(account.username, account.id, account.role);
    }

    @Override
    public synchronized Optional<StaffSession> currentStaff() {
        return Optional.ofNullable(session);
    }

    @Override
    public synchronized void logout() {
        session = null;
    }

    /** Ends the session as if the server had revoked it, so the next call fails with {@code NOT_LOGGED_IN}. */
    public synchronized void expireSession() {
        session = null;
    }

    /** Audit rows written so far ({@code ACTION target outcome}), like the server's {@code audit_log}. */
    public synchronized List<String> auditLog() {
        return List.copyOf(audit);
    }

    // ---- Staff endpoints ----

    @Override
    public synchronized String createMember(NewMember n) {
        requireLogin();
        if (n == null || blank(n.fullName()) || n.fullName().length() > 100 || blank(n.email()) || !n.email().contains("@")
                || n.dateOfBirth() == null || !n.dateOfBirth().isBefore(LocalDate.now(clock))
                || n.cccd() == null || !CCCD.matcher(n.cccd()).matches()
                || n.phone() == null || !PHONE.matcher(n.phone()).matches()
                || !MEMBER_TYPES.contains(n.memberType())
                || n.initialPassword() == null || n.initialPassword().length() < 10 || n.initialPassword().length() > 128) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        String email = n.email().strip().toLowerCase(Locale.ROOT);
        boolean taken = members.values().stream()
                .anyMatch(m -> m.email.equalsIgnoreCase(email) || m.cccd.equals(n.cccd()));
        if (taken) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Member m = newMember(n.fullName().strip(), email, n.dateOfBirth(), n.cccd(), n.phone(), n.memberType());
        audit.add("MEMBER_REGISTER " + m.id + " OK");
        return m.id;
    }

    @Override
    public synchronized Page<MemberSummary> searchMembers(String q, int page, int size) {
        requireLogin();
        String query = q == null ? "" : q.strip();
        if (page < 0 || size < 1 || query.length() > 100) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        int pageSize = Math.min(size, 50);
        String needle = query.toLowerCase(Locale.ROOT);
        List<Member> hits = members.values().stream()
                .filter(m -> query.isEmpty()
                        || (CCCD.matcher(query).matches() && m.cccd.equals(query))
                        || m.fullName.toLowerCase(Locale.ROOT).contains(needle)
                        || m.email.toLowerCase(Locale.ROOT).contains(needle)
                        || m.phone.contains(needle))
                .sorted(Comparator.comparing((Member m) -> m.fullName).thenComparing(m -> m.id))
                .toList();
        int from = (int) Math.min((long) page * pageSize, hits.size());
        int to = Math.min(from + pageSize, hits.size());
        List<MemberSummary> items = hits.subList(from, to).stream()
                .map(m -> new MemberSummary(m.id, m.fullName, m.email, m.memberType, m.status,
                        "********" + m.cccd.substring(m.cccd.length() - 4)))
                .toList();
        return new Page<>(items, page, pageSize, hits.size());
    }

    @Override
    public synchronized MemberDetail member(String memberId) {
        requireLogin();
        Member m = findMember(memberId);
        audit.add("MEMBER_VIEW " + m.id + " OK");
        List<MemberCard> list = cards.values().stream()
                .filter(c -> c.memberId.equals(m.id))
                .sorted(Comparator.comparing((Card c) -> c.issuedAt).thenComparing(c -> c.cardId).reversed())
                .map(c -> new MemberCard(c.cardId, c.status, c.issuedAt, c.modulus != null))
                .toList();
        return new MemberDetail(m.id, m.fullName, m.email, m.dateOfBirth, m.cccd, m.phone, m.memberType, m.status,
                m.mustChangePassword, m.createdAt, list);
    }

    @Override
    public synchronized MemberDetail updateMember(String memberId, MemberUpdate u) {
        requireLogin();
        Member m = findMember(memberId);
        if (u == null || blank(u.fullName()) || u.fullName().length() > 100 || blank(u.email()) || !u.email().contains("@")
                || u.dateOfBirth() == null || !u.dateOfBirth().isBefore(LocalDate.now(clock))
                || u.cccd() == null || !CCCD.matcher(u.cccd()).matches()
                || u.phone() == null || !PHONE.matcher(u.phone()).matches()
                || !MEMBER_TYPES.contains(u.memberType())
                || !(MemberUpdate.ACTIVE.equals(u.status()) || MemberUpdate.SUSPENDED.equals(u.status()))) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        String email = u.email().strip().toLowerCase(Locale.ROOT);
        boolean taken = members.values().stream()
                .anyMatch(o -> !o.id.equals(m.id) && (o.email.equalsIgnoreCase(email) || o.cccd.equals(u.cccd())));
        if (taken) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        m.fullName = u.fullName().strip();
        m.email = email;
        m.dateOfBirth = u.dateOfBirth();
        m.cccd = u.cccd();
        m.phone = u.phone();
        m.memberType = u.memberType();
        m.status = u.status();
        audit.add("MEMBER_UPDATE " + m.id + " OK");
        return member(memberId);
    }

    @Override
    public synchronized IssuedCard createCard(String memberId) {
        requireLogin();
        Member m = findMember(memberId);
        for (Card other : cards.values()) {
            if (other.memberId.equals(m.id) && (other.status.equals(CARD_ACTIVE) || other.status.equals(CARD_BLOCKED))) {
                other.status = CARD_REVOKED;
                audit.add("CARD_STATUS " + other.cardId + " OK");
            }
        }
        Card c = new Card();
        c.cardId = String.format("5E%014X", nextCard++);
        c.memberId = m.id;
        c.issuedAt = clock.instant();
        cards.put(c.cardId, c);
        audit.add("CARD_ISSUE " + c.cardId + " OK");
        return new IssuedCard(c.cardId, deriveAdminKey(c.cardId));
    }

    @Override
    public synchronized byte[] adminResponse(String cardId, byte[] challenge) {
        requireLogin();
        String id = cardId(cardId);
        if (challenge == null || challenge.length != 16) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        if (challenge[0] == 1 && !ROLE_ADMIN.equals(session.role())) {
            audit.add("CARD_ADMIN_AUTH_PIN_RESET " + id + " DENIED_ROLE_" + session.role());
            throw new ApiException(403, "FORBIDDEN");
        }
        Card c = cards.get(id);
        if (c == null) {
            audit.add("CARD_ADMIN_AUTH " + id + " NOT_FOUND");
            throw new ApiException(404, "NOT_FOUND");
        }
        if (!c.status.equals(CARD_ACTIVE) && !c.status.equals(CARD_BLOCKED)) {
            audit.add("CARD_ADMIN_AUTH " + id + " CARD_" + c.status);
            throw new ApiException(403, "CARD_NOT_ACTIVE");
        }
        audit.add("CARD_ADMIN_AUTH " + id + " OK");
        byte[] key = deriveAdminKey(id);
        try {
            Cipher aes = Cipher.getInstance("AES/ECB/NoPadding");
            aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
            return aes.doFinal(challenge);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    @Override
    public synchronized void registerPublicKey(String cardId, RSAPublicKey key) {
        requireLogin();
        String id = cardId(cardId);
        if (key == null || key.getModulus().bitLength() != 2048 || !key.getPublicExponent().equals(BigInteger.valueOf(65537))) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Card c = cards.get(id);
        if (c == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (c.status.equals(CARD_REVOKED)) {
            throw new ApiException(403, "CARD_NOT_ACTIVE");
        }
        if (c.modulus != null) {
            boolean same = c.modulus.equals(key.getModulus()) && c.exponent.equals(key.getPublicExponent());
            audit.add("CARD_KEY " + id + (same ? " UNCHANGED" : " REFUSED_OVERWRITE"));
            if (!same) {
                throw new ApiException(409, "KEY_ALREADY_REGISTERED");
            }
            return;
        }
        c.modulus = key.getModulus();
        c.exponent = key.getPublicExponent();
        audit.add("CARD_KEY " + id + " REGISTERED");
    }

    @Override
    public synchronized CardOwner cardOwner(String cardId) {
        requireLogin();
        Card c = cards.get(cardId == null ? null : cardId.toUpperCase(Locale.ROOT));
        if (c == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        Member m = findMember(c.memberId);
        audit.add("CARD_VIEW " + c.cardId + " OK");
        return new CardOwner(c.cardId, m.id, m.fullName, c.status, c.issuedAt);
    }

    @Override
    public synchronized void setCardStatus(String cardId, String status) {
        requireLogin();
        if (status == null || !CARD_STATUSES.contains(status)) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Card c = cards.get(cardId(cardId));
        if (c == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (c.status.equals(CARD_REVOKED) && !status.equals(CARD_REVOKED)) {
            throw new ApiException(403, "CARD_NOT_ACTIVE");
        }
        c.status = status;
        audit.add("CARD_STATUS " + c.cardId + " OK");
    }

    @Override
    public synchronized List<Loan> memberLoans(String memberId) {
        requireLogin();
        Member m = findMember(memberId);
        sweep();
        audit.add("MEMBER_LOANS_VIEW " + m.id + " OK");
        return openLoansFor(m.id);
    }

    @Override
    public synchronized List<Fine> memberFines(String memberId) {
        requireLogin();
        Member m = findMember(memberId);
        audit.add("MEMBER_FINES_VIEW " + m.id + " OK");
        return finesFor(m.id);
    }

    @Override
    public synchronized Loan deskCheckout(String memberId, String tagId) {
        requireLogin();
        sweep();
        Member m = findMember(memberId);
        Copy copy = pick(m, List.of(tagId)).getFirst();
        LoanRow row = openTicket(m, copy);
        handOver(row);
        return toLoan(row);
    }

    @Override
    public synchronized ReturnResult deskReturn(String tagId) {
        return deskReturn(tagId, 0);
    }

    @Override
    public synchronized ReturnResult deskReturn(String tagId, long damageVnd) {
        requireLogin();
        sweep();
        if (damageVnd < 0 || damageVnd > 2_000_000) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        LoanRow open = openByTag(tagId, Loan.BORROWED, "LOAN_RETURN");
        Instant now = clock.instant();
        open.returnedAt = now;
        open.status = Loan.RETURNED;
        refund(open);
        Fine charged = charge(open, overdueFine(open, now) + damageVnd);
        audit.add("LOAN_RETURN " + open.loanId + (charged != null ? " OK_FINED" : " OK"));
        return new ReturnResult(toLoan(open), charged);
    }

    @Override
    public synchronized ReturnPreview returnPreview(String tagId) {
        requireLogin();
        sweep();
        LoanRow open = openByTag(tagId, Loan.BORROWED, "TICKETS_VIEW");
        return new ReturnPreview(toTicket(open), overdueFine(open, clock.instant()));
    }

    @Override
    public synchronized List<Ticket> tickets(String state) {
        requireLogin();
        sweep();
        Instant now = clock.instant();
        java.util.function.Predicate<LoanRow> keep = switch (state == null ? "" : state) {
            case Loan.PENDING -> l -> l.status.equals(Loan.PENDING);
            case Loan.BORROWED -> l -> l.status.equals(Loan.BORROWED);
            case Ticket.OVERDUE -> l -> l.status.equals(Loan.BORROWED) && l.dueAt.isBefore(now);
            case Ticket.CLOSED -> l -> l.returnedAt != null;
            default -> throw new ApiException(400, "VALIDATION_FAILED");
        };
        audit.add("TICKETS_VIEW " + state + " OK");
        return loans.values().stream().filter(keep)
                .sorted(Comparator.comparing((LoanRow l) -> l.outAt).reversed())
                .limit(200).map(this::toTicket).toList();
    }

    @Override
    public synchronized Loan confirmTicket(String tagId) {
        requireLogin();
        Copy copy = copiesByTag.get(tagId(tagId));
        LoanRow row = openByTag(tagId, Loan.PENDING, "LOAN_OUT");
        if (row.expiresAt.isBefore(clock.instant())) {
            sweep();
            audit.add("LOAN_OUT " + copy.tagId + " DENIED_TICKET_EXPIRED");
            throw new ApiException(409, "TICKET_EXPIRED");
        }
        handOver(row);
        return toLoan(row);
    }

    @Override
    public synchronized void cancelTicket(String loanId) {
        requireLogin();
        LoanRow row = loans.get(uuid(loanId));
        if (row == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (!row.status.equals(Loan.PENDING)) {
            throw new ApiException(409, "CONFLICT");
        }
        cancel(row);
        audit.add("LOAN_CANCEL " + row.loanId + " OK");
    }

    @Override
    public synchronized Fine payFine(String fineId) {
        requireLogin();
        String id = uuid(fineId);
        FineRow row = fines.get(id);
        if (row == null) {
            audit.add("FINE_PAY " + id + " NOT_FOUND");
            throw new ApiException(404, "NOT_FOUND");
        }
        if (row.paidAt != null) {
            audit.add("FINE_PAY " + id + " ALREADY_PAID");
            throw new ApiException(409, "CONFLICT");
        }
        row.paidAt = clock.instant();
        audit.add("FINE_PAY " + id + " OK");
        return toFine(row);
    }

    @Override
    public synchronized Wallet memberWallet(String memberId) {
        requireLogin();
        Member m = findMember(memberId);
        audit.add("MEMBER_WALLET_VIEW " + m.id + " OK");
        return walletOf(m);
    }

    @Override
    public synchronized Wallet cashTopup(String memberId, long amountVnd) {
        requireLogin();
        Member m = findMember(memberId);
        if (amountVnd < MIN_TOPUP_VND || amountVnd > MAX_TOPUP_VND) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        credit(m, amountVnd, WalletTx.TOPUP_CASH, null);
        audit.add("WALLET_CASH_TOPUP " + m.id + " OK");
        chargeIfDue(m);
        return walletOf(m);
    }

    /** Test/demo helper: sets the date the annual fee is paid until, e.g. yesterday to make it due. */
    public synchronized void setFeePaidUntil(String memberId, LocalDate date) {
        findMember(memberId).feePaidUntil = date;
    }

    /** Test/demo helper: the current balance of a member. */
    public synchronized long balanceOf(String memberId) {
        return findMember(memberId).balanceVnd;
    }

    /** Test/demo helper: adds an unpaid fine for {@code memberId}. */
    public synchronized Fine addUnpaidFine(String memberId, int amountVnd) {
        Member m = findMember(memberId);
        FineRow row = new FineRow();
        row.fineId = UUID.randomUUID().toString();
        row.loanId = null;
        row.memberId = m.id;
        row.amountVnd = amountVnd;
        row.assessedAt = clock.instant();
        fines.put(row.fineId, row);
        return toFine(row);
    }

    // ---- MemberSession backing (shared state for FakeMemberSession) ----

    synchronized byte[] issueChallenge(String cardId) {
        String id = cardId(cardId);
        Card c = cards.get(id);
        if (c == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (!CARD_ACTIVE.equals(c.status)) {
            throw new ApiException(403, "CARD_NOT_ACTIVE");
        }
        byte[] nonce = new byte[32];
        RANDOM.nextBytes(nonce);
        challenges.add(new PendingChallenge(id, nonce, clock.instant().plusSeconds(60)));
        return Arrays.copyOf(nonce, nonce.length);
    }

    synchronized String authenticateCard(String cardId, byte[] nonce, byte[] signature) {
        String id = cardId(cardId);
        if (nonce == null || nonce.length != 32 || signature == null || signature.length != 256) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Card c = cards.get(id);
        if (c == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (!CARD_ACTIVE.equals(c.status)) {
            throw new ApiException(403, "CARD_NOT_ACTIVE");
        }
        PendingChallenge match = null;
        for (PendingChallenge ch : challenges) {
            if (ch.cardId.equals(id) && Arrays.equals(ch.nonce, nonce)) {
                match = ch;
                break;
            }
        }
        if (match == null || match.used || clock.instant().isAfter(match.expiresAt)) {
            throw new ApiException(401, "CHALLENGE_EXPIRED");
        }
        match.used = true;
        if (c.modulus == null || c.exponent == null) {
            audit.add("CARD_AUTH " + id + " FAILED");
            throw new ApiException(401, "CARD_AUTH_FAILED");
        }
        if (!verifyRsaSignature(id, nonce, signature, c.modulus, c.exponent)) {
            audit.add("CARD_AUTH " + id + " FAILED");
            throw new ApiException(401, "CARD_AUTH_FAILED");
        }
        audit.add("CARD_AUTH " + id + " OK");
        chargeIfDue(findMember(c.memberId));
        return c.memberId;
    }

    /**
     * Card signature at a point of use (card-spec v3 §8): spends a pending nonce of {@code cardId}, requires an ACTIVE
     * card and a signature over {@code cardId ‖ SHA-256(nonce ‖ bind)}. Returns the card's member.
     */
    synchronized String verifyAtPoint(String cardId, byte[] nonce, byte[] signature, String bind) {
        String id = cardId(cardId);
        if (nonce == null || nonce.length != 32 || signature == null || signature.length != 256) {
            throw new ApiException(403, "CARD_SIGNATURE_REQUIRED");
        }
        Card c = cards.get(id);
        if (c == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        PendingChallenge match = null;
        for (PendingChallenge ch : challenges) {
            if (ch.cardId.equals(id) && Arrays.equals(ch.nonce, nonce)) {
                match = ch;
                break;
            }
        }
        if (match == null || match.used || clock.instant().isAfter(match.expiresAt)) {
            throw new ApiException(401, "CHALLENGE_EXPIRED");
        }
        match.used = true;
        if (!CARD_ACTIVE.equals(c.status)) {
            throw new ApiException(403, "CARD_NOT_ACTIVE");
        }
        byte[] signed = shelftap.desktop.ui.flow.CardFlows.boundNonce(nonce, bind);
        if (c.modulus == null || !verifyRsaSignature(id, signed, signature, c.modulus, c.exponent)) {
            audit.add("CARD_POINT_AUTH " + id + " BAD_SIGNATURE");
            throw new ApiException(401, "CARD_AUTH_FAILED");
        }
        audit.add("CARD_POINT_AUTH " + id + " " + bind);
        return c.memberId;
    }

    synchronized Me memberMe(String memberId) {
        Member m = findMember(memberId);
        return new Me(m.id, m.fullName, m.email, m.memberType, m.status, m.historyEnabled, m.mustChangePassword,
                m.balanceVnd, m.feePaidUntil, annualFee(m));
    }

    /** {@code POST /api/me/card/blocked}: the card comes from the session (the card that logged in), never from the client. */
    synchronized void blockCardOfSession(String sessionCardId) {
        Card c = sessionCardId == null ? null : cards.get(sessionCardId);
        if (c == null) {
            throw new ApiException(403, "FORBIDDEN");
        }
        if (CARD_ACTIVE.equals(c.status)) {
            c.status = CARD_BLOCKED;
        }
        audit.add("CARD_STATUS " + c.cardId + " OK_MEMBER");
    }

    synchronized Wallet walletFor(String memberId) {
        return walletOf(findMember(memberId));
    }

    synchronized Topup createTopupFor(String memberId, long amountVnd) {
        Member m = findMember(memberId);
        if (amountVnd < MIN_TOPUP_VND || amountVnd > MAX_TOPUP_VND) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        TopupRow t = new TopupRow();
        t.topupId = UUID.randomUUID().toString();
        t.memberId = m.id;
        t.amountVnd = amountVnd;
        t.expiresAt = clock.instant().plus(TOPUP_VALID);
        topups.put(t.topupId, t);
        audit.add("WALLET_QR_TOPUP " + t.topupId + " CREATED");
        return toTopup(t);
    }

    synchronized Topup topupFor(String memberId, String topupId) {
        TopupRow t = topups.get(uuid(topupId));
        if (t == null || !t.memberId.equals(memberId)) {
            throw new ApiException(404, "NOT_FOUND");
        }
        return toTopup(t);
    }

    /** Dev callback: the bank says the transfer arrived. Idempotent; an expired top-up cannot be confirmed. */
    synchronized Topup confirmTopup(String topupId) {
        TopupRow t = topups.get(uuid(topupId));
        if (t == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (t.paidAt != null) {
            return toTopup(t);
        }
        if (!clock.instant().isBefore(t.expiresAt)) {
            audit.add("WALLET_QR_TOPUP " + t.topupId + " EXPIRED");
            throw new ApiException(409, "CONFLICT");
        }
        Member m = findMember(t.memberId);
        t.paidAt = clock.instant();
        credit(m, t.amountVnd, WalletTx.TOPUP_QR, t.topupId);
        audit.add("WALLET_QR_TOPUP " + t.topupId + " OK");
        chargeIfDue(m);
        return toTopup(t);
    }

    synchronized Fine payFineFromBalanceFor(String memberId, String fineId) {
        String id = uuid(fineId);
        FineRow row = fines.get(id);
        if (row == null || !row.memberId.equals(memberId)) {
            audit.add("FINE_PAY " + id + " NOT_FOUND");
            throw new ApiException(404, "NOT_FOUND");
        }
        if (row.paidAt != null) {
            audit.add("FINE_PAY " + id + " ALREADY_PAID");
            throw new ApiException(409, "CONFLICT");
        }
        Member m = findMember(memberId);
        if (m.balanceVnd < row.amountVnd) {
            audit.add("FINE_PAY " + id + " DENIED_INSUFFICIENT_BALANCE");
            throw new ApiException(409, "INSUFFICIENT_BALANCE");
        }
        debit(m, row.amountVnd, WalletTx.FINE_PAYMENT, id);
        row.paidAt = clock.instant();
        audit.add("FINE_PAY " + id + " OK_BALANCE");
        return toFine(row);
    }

    // ---- Wallet internals (every balance change writes one transaction; the balance never goes negative) ----

    private void credit(Member m, long amountVnd, String kind, String refId) {
        m.balanceVnd += amountVnd;
        m.walletTx.add(new WalletTx(UUID.randomUUID().toString(), amountVnd, kind, refId, m.balanceVnd, clock.instant()));
    }

    private void debit(Member m, long amountVnd, String kind, String refId) {
        if (m.balanceVnd < amountVnd) {
            throw new ApiException(409, "INSUFFICIENT_BALANCE");
        }
        m.balanceVnd -= amountVnd;
        m.walletTx.add(new WalletTx(UUID.randomUUID().toString(), -amountVnd, kind, refId, m.balanceVnd, clock.instant()));
    }

    private static long annualFee(Member m) {
        return ANNUAL_FEE_VND.getOrDefault(m.memberType, 0L);
    }

    private boolean feeDue(Member m) {
        return m.feePaidUntil.isBefore(LocalDate.now(clock));
    }

    /**
     * Annual fee check (API.md): when {@code feePaidUntil < today} and the balance covers the fee, deduct it and move
     * the date one year on (to today + 1 year if that is still in the past). Runs after card auth and after every
     * top-up. A zero fee (STAFF) only moves the date.
     */
    private void chargeIfDue(Member m) {
        if (!feeDue(m)) {
            return;
        }
        long fee = annualFee(m);
        if (m.balanceVnd < fee) {
            return;
        }
        LocalDate today = LocalDate.now(clock);
        if (fee > 0) {
            debit(m, fee, WalletTx.ANNUAL_FEE, null);
        }
        LocalDate next = m.feePaidUntil.plusYears(1);
        m.feePaidUntil = next.isBefore(today) ? today.plusYears(1) : next;
        audit.add("ANNUAL_FEE " + m.id + " OK");
    }

    private Wallet walletOf(Member m) {
        List<WalletTx> newest = new ArrayList<>(m.walletTx);
        java.util.Collections.reverse(newest);
        if (newest.size() > WALLET_TX_SHOWN) {
            newest = newest.subList(0, WALLET_TX_SHOWN);
        }
        return new Wallet(m.balanceVnd, m.feePaidUntil, annualFee(m), newest);
    }

    private Topup toTopup(TopupRow t) {
        String status = t.paidAt != null ? Topup.PAID
                : clock.instant().isBefore(t.expiresAt) ? Topup.PENDING : Topup.EXPIRED;
        return new Topup(t.topupId, t.amountVnd, "SHELFTAP-TOPUP|" + t.topupId + "|" + t.amountVnd, status,
                t.expiresAt, t.paidAt);
    }

    synchronized List<Loan> openLoansFor(String memberId) {
        findMember(memberId);
        sweep();
        return loans.values().stream()
                .filter(l -> memberId.equals(l.memberId) && l.returnedAt == null)
                .sorted(Comparator.comparing((LoanRow l) -> l.dueAt).thenComparing(l -> l.loanId))
                .map(this::toLoan)
                .toList();
    }

    synchronized List<Fine> finesFor(String memberId) {
        findMember(memberId);
        return fines.values().stream()
                .filter(f -> memberId.equals(f.memberId))
                .sorted(Comparator.comparing((FineRow f) -> f.assessedAt).reversed())
                .map(FakeLibraryApi::toFine)
                .toList();
    }

    synchronized BookOffer offerFor(String memberId, String tagId) {
        findMember(memberId);
        sweep();
        String tag = tagId(tagId);
        Copy copy = copiesByTag.get(tag);
        if (copy == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        String reason = !copy.lendable || isOut(copy) ? "COPY_NOT_AVAILABLE" : null;
        return new BookOffer(tag, copy.title, copy.barcode, copy.depositVnd, reason == null, reason);
    }

    synchronized long depositTotal(List<String> tagIds) {
        return tagIds.stream().map(t -> copiesByTag.get(tagId(t))).filter(java.util.Objects::nonNull).mapToLong(c -> c.depositVnd).sum();
    }

    /** A one-book request ({@code POST /api/loans}). */
    synchronized Loan checkoutFor(String memberId, String tagId) {
        return requestFor(memberId, List.of(tagId)).getFirst();
    }

    /** All or nothing, like the server: every check runs before the first write. */
    synchronized List<Loan> requestFor(String memberId, List<String> tagIds) {
        sweep();
        Member m = findMember(memberId);
        List<Loan> made = new ArrayList<>();
        for (Copy copy : pick(m, tagIds)) {
            LoanRow row = openTicket(m, copy);
            row.status = Loan.PENDING;
            row.expiresAt = row.outAt.plus(PICKUP_WINDOW);
            audit.add("LOAN_REQUEST " + row.loanId + " OK");
            made.add(toLoan(row));
        }
        return made;
    }

    synchronized boolean bookMayLeave(String gateKey, String tagId) {
        if (gateKey == null || gateKey.isBlank()) {
            throw new ApiException(403, "FORBIDDEN");
        }
        String tag = tagId(tagId);
        Copy copy = copiesByTag.get(tag);
        if (copy == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        boolean borrowed = loans.values().stream()
                .anyMatch(l -> l.copy == copy && l.returnedAt == null && l.status.equals(Loan.BORROWED));
        audit.add("GATE_CHECK " + tag + (borrowed ? " ON_LOAN" : " NOT_ON_LOAN"));
        return borrowed;
    }

    private boolean isOut(Copy copy) {
        return loans.values().stream().anyMatch(l -> l.copy.copyId.equals(copy.copyId) && l.returnedAt == null);
    }

    private List<Copy> pick(Member m, List<String> tagIds) {
        if (tagIds == null || tagIds.isEmpty() || tagIds.stream().distinct().count() != tagIds.size()) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        List<Copy> picked = new ArrayList<>();
        long total = 0;
        for (String raw : tagIds) {
            String tag = tagId(raw);
            Copy copy = copiesByTag.get(tag);
            if (copy == null) {
                throw deny(tag, 404, "NOT_FOUND");
            }
            if (!copy.lendable || isOut(copy)) {
                throw deny(tag, 409, "COPY_NOT_AVAILABLE");
            }
            total += copy.depositVnd;
            picked.add(copy);
        }
        String first = picked.getFirst().tagId;
        if (!"ACTIVE".equals(m.status)) {
            throw deny(first, 403, "FORBIDDEN");
        }
        if (feeDue(m) && annualFee(m) > 0) { // like the server: a zero fee (STAFF) never blocks a loan
            throw deny(first, 409, "MEMBERSHIP_FEE_DUE");
        }
        if (fines.values().stream().anyMatch(f -> m.id.equals(f.memberId) && f.paidAt == null)) {
            throw deny(first, 409, "UNPAID_FINE");
        }
        long open = loans.values().stream().filter(l -> m.id.equals(l.memberId) && l.returnedAt == null).count();
        if (open + picked.size() > terms.maxLoans()) {
            throw deny(first, 409, "LOAN_LIMIT_REACHED");
        }
        if (m.balanceVnd < total) {
            throw deny(first, 409, "INSUFFICIENT_BALANCE");
        }
        return picked;
    }

    private ApiException deny(String tag, int status, String code) {
        audit.add("LOAN_OUT " + tag + " DENIED_" + code);
        return new ApiException(status, code);
    }

    private LoanRow openTicket(Member m, Copy copy) {
        Instant now = clock.instant();
        LoanRow row = new LoanRow();
        row.loanId = UUID.randomUUID().toString();
        row.copy = copy;
        row.memberId = m.id;
        row.outAt = now;
        row.dueAt = now.plus(Duration.ofDays(terms.days()));
        row.depositVnd = copy.depositVnd;
        debit(m, row.depositVnd, WalletTx.DEPOSIT_HOLD, row.loanId);
        loans.put(row.loanId, row);
        return row;
    }

    private void handOver(LoanRow row) {
        Instant now = clock.instant();
        row.status = Loan.BORROWED;
        row.outAt = now;
        row.dueAt = now.plus(Duration.ofDays(terms.days()));
        row.expiresAt = null;
        audit.add("LOAN_OUT " + row.loanId + " OK");
    }

    private void cancel(LoanRow row) {
        row.status = Loan.CANCELLED;
        row.returnedAt = clock.instant();
        row.expiresAt = null;
        refund(row);
    }

    private void refund(LoanRow row) {
        if (row.depositVnd > 0) {
            credit(findMember(row.memberId), row.depositVnd, WalletTx.DEPOSIT_REFUND, row.loanId);
        }
    }

    /** Takes {@code amount} from the wallet as far as it goes; what is left stays an unpaid fine. */
    private Fine charge(LoanRow row, long amount) {
        if (amount <= 0) {
            return null;
        }
        Member m = findMember(row.memberId);
        long paid = Math.min(amount, m.balanceVnd);
        if (paid > 0) {
            debit(m, paid, WalletTx.FINE_PAYMENT, row.loanId);
        }
        FineRow f = new FineRow();
        f.fineId = UUID.randomUUID().toString();
        f.loanId = row.loanId;
        f.memberId = row.memberId;
        f.amountVnd = Math.toIntExact(paid == amount ? amount : amount - paid);
        f.assessedAt = clock.instant();
        f.paidAt = paid == amount ? f.assessedAt : null;
        fines.put(f.fineId, f);
        return toFine(f);
    }

    private long overdueFine(LoanRow row, Instant now) {
        return now.isAfter(row.dueAt) ? (Duration.between(row.dueAt, now).toSeconds() + 86_399) / 86_400 * terms.finePerDayVnd() : 0;
    }

    /** The server's one-minute job, run on demand: lapsed requests are cancelled, long-overdue books are lost. */
    private void sweep() {
        Instant now = clock.instant();
        for (LoanRow row : List.copyOf(loans.values())) {
            if (row.status.equals(Loan.PENDING) && row.expiresAt.isBefore(now)) {
                cancel(row);
                audit.add("LOAN_CANCEL " + row.loanId + " EXPIRED");
            } else if (row.status.equals(Loan.BORROWED) && row.dueAt.isBefore(now.minus(LOST_AFTER))) {
                row.status = Loan.LOST;
                row.returnedAt = now;
                row.copy.lendable = false;
                charge(row, Math.max(0, row.copy.priceVnd - row.depositVnd));
                audit.add("LOAN_LOST " + row.loanId + " OK");
            }
        }
    }

    private LoanRow openByTag(String tagId, String status, String action) {
        String tag = tagId(tagId);
        Copy copy = copiesByTag.get(tag);
        return loans.values().stream()
                .filter(l -> l.copy == copy && l.returnedAt == null && l.status.equals(status))
                .findFirst().orElseThrow(() -> {
                    audit.add(action + " " + tag + " DENIED_NOT_FOUND");
                    return new ApiException(404, "NOT_FOUND");
                });
    }

    private Ticket toTicket(LoanRow r) {
        boolean open = r.returnedAt == null;
        boolean pending = r.status.equals(Loan.PENDING);
        Instant now = clock.instant();
        int overdue = r.status.equals(Loan.BORROWED) && now.isAfter(r.dueAt)
                ? (int) ((Duration.between(r.dueAt, now).toSeconds() + 86_399) / 86_400) : 0;
        return new Ticket(r.loanId, open ? r.memberId : null, open ? findMember(r.memberId).fullName : null,
                r.copy.title, r.copy.barcode, r.copy.tagId, r.status, r.depositVnd, r.outAt, pending ? null : r.outAt,
                pending ? null : r.dueAt, r.returnedAt, r.expiresAt, overdue);
    }

    synchronized Loan renewFor(String memberId, String loanId) {
        String id = uuid(loanId);
        LoanRow row = loans.get(id);
        if (row == null || !memberId.equals(row.memberId)) {
            audit.add("LOAN_RENEW " + id + " DENIED_NOT_FOUND");
            throw new ApiException(404, "NOT_FOUND");
        }
        Member m = findMember(memberId);
        Instant now = clock.instant();
        if (!row.status.equals(Loan.BORROWED) || !"ACTIVE".equals(m.status) || row.renewals >= terms.maxRenewals() || now.isAfter(row.dueAt)) {
            audit.add("LOAN_RENEW " + id + " DENIED_RENEWAL_NOT_ALLOWED");
            throw new ApiException(409, "RENEWAL_NOT_ALLOWED");
        }
        row.dueAt = row.dueAt.plus(Duration.ofDays(terms.days()));
        row.renewals++;
        audit.add("LOAN_RENEW " + id + " OK");
        return toLoan(row);
    }

    private Loan toLoan(LoanRow r) {
        Instant now = clock.instant();
        boolean renewable = r.returnedAt == null && r.status.equals(Loan.BORROWED) && r.renewals < terms.maxRenewals() && !now.isAfter(r.dueAt);
        return new Loan(r.loanId, r.copy.copyId, r.copy.titleId, r.copy.title, r.copy.barcode,
                r.outAt, r.dueAt, r.returnedAt, r.renewals, renewable,
                r.status, r.depositVnd, r.expiresAt);
    }

    private static Fine toFine(FineRow r) {
        return new Fine(r.fineId, r.loanId, r.amountVnd, r.paidAt);
    }

    private static boolean verifyRsaSignature(String cardId, byte[] nonce, byte[] signature,
                                              BigInteger modulus, BigInteger exponent) {
        try {
            PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(modulus, exponent));
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initVerify(pub);
            sig.update(HexFormat.of().parseHex(cardId));
            sig.update(nonce);
            return sig.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    /** The admin key this fake hands out for {@code cardId}: HMAC-SHA256(fake master, "ShelfTap-admin" ‖ id bytes)[0..16). */
    public static byte[] deriveAdminKey(String cardId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(FAKE_MASTER, "HmacSHA256"));
            mac.update("ShelfTap-admin".getBytes(StandardCharsets.US_ASCII));
            mac.update(HexFormat.of().parseHex(cardId));
            return Arrays.copyOf(mac.doFinal(), 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- helpers ----

    private void requireLogin() {
        if (session == null) {
            throw new ApiException(0, ApiException.NOT_LOGGED_IN);
        }
    }

    private Member findMember(String memberId) {
        String id = uuid(memberId);
        Member m = members.get(id);
        if (m == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        return m;
    }

    private static String uuid(String raw) {
        try {
            return UUID.fromString(raw == null ? "" : raw.strip()).toString();
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
    }

    private static String cardId(String cardId) {
        String id = cardId == null ? "" : cardId.strip().toUpperCase(Locale.ROOT);
        if (!HEX_16.matcher(id).matches()) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        return id;
    }

    private static String tagId(String tagId) {
        String id = tagId == null ? "" : tagId.strip().toUpperCase(Locale.ROOT);
        if (!HEX_16.matcher(id).matches()) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        return id;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
