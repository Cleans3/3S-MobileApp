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
import java.util.Set;
import java.util.TreeSet;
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
    public static final String ADMIN_USERNAME = "admin";
    /** Fake only. */
    public static final String ADMIN_PASSWORD = "fake-admin-pass";
    public static final String ADMIN_ID = "00000000-0000-4000-8000-000000000002";

    private static final int LOAN_DAYS = 14;
    private static final int MAX_LOANS = 5;
    private static final int MAX_RENEWALS = 1;
    private static final int FINE_PER_DAY_VND = 1000;
    /** {@code shelftap.fees.*} of the server: the base fee less the member's biggest discount. */
    private static final long ANNUAL_FEE_BASE_VND = 100_000;
    private static final Map<String, Integer> DISCOUNT_PERCENT = Map.of("STUDENT", 50, "STAFF", 100);
    /** {@code shelftap.loan.replacement-default-vnd} and {@code minor-damage-percent}. */
    private static final int REPLACEMENT_VND = 150_000;
    private static final int MINOR_DAMAGE_PERCENT = 30;
    private static final long MAX_CHARGE_VND = 10_000_000;
    private static final List<String> OUTCOMES = List.of("LOST", "DAMAGED_MAJOR", "DAMAGED_MINOR", "DISMISS");
    public static final long MIN_TOPUP_VND = 10_000;
    public static final long MAX_TOPUP_VND = 2_000_000;
    private static final Duration TOPUP_VALID = Duration.ofMinutes(10);
    private static final int WALLET_TX_SHOWN = 20;
    private static final byte[] FAKE_MASTER = "ShelfTap fake master key, not secret".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern HEX_16 = Pattern.compile("[0-9A-F]{16}");
    private static final Pattern TAG_ID = Pattern.compile("[0-9A-F]{14}|[0-9A-F]{16}");
    private static final Pattern CCCD = Pattern.compile("\\d{12}");
    private static final Pattern PHONE = Pattern.compile("\\+?\\d{8,15}");
    private static final Pattern ISBN = Pattern.compile("[0-9Xx-]{10,17}");
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._-]{3,50}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final class Member {
        String id;
        String fullName;
        String email;
        LocalDate dateOfBirth;
        String cccd;
        String phone;
        Set<String> discounts = Set.of();
        String status = "ACTIVE";
        boolean mustChangePassword = true;
        boolean historyEnabled = true;
        /** False for a member who registered in the app and has not been identified at the desk (no dob/cccd/phone). */
        boolean identityVerified = true;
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
        /** Pays the bills when confirmed ({@code { settle: true }}). */
        boolean settle;
    }

    private static final class Card {
        String cardId;
        String memberId;
        String status = CARD_ACTIVE;
        Instant issuedAt;
        BigInteger modulus;
        BigInteger exponent;
    }

    private static final class Title {
        String titleId;
        String isbn;
        String title;
        List<String> authors;
        List<String> subjects;
        String coverUrl;
    }

    private static final class Copy {
        String copyId;
        String titleId;
        String title;
        String barcode;
        String tagId;
        String shelf;
        String status = "LENDABLE";
    }

    private static final class StaffRow {
        String staffId;
        String username;
        String email;
        String password;
        String role;
        boolean active = true;
        boolean mustChange;
        Instant createdAt;
    }

    private static final class LoanRow {
        String loanId;
        Copy copy;
        String memberId;
        Instant outAt;
        Instant dueAt;
        Instant returnedAt;
        int renewals;
        String ticketId;
        String ticketCode;
        /** The OPEN lost/damaged report, or null. */
        Ticket.Report report;
        boolean closedAsLost;
    }

    /** A READY reservation: the fake has no waiting queue, so a reservation always holds a free copy. */
    private static final class Hold {
        String reservationId;
        String ticketId;
        String ticketCode;
        String memberId;
        Copy copy;
        Instant readyAt;
    }

    private static final class FineRow {
        String fineId;
        String loanId;
        String memberId;
        int amountVnd;
        String kind = "OVERDUE";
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

    private final Clock clock;
    private final Map<String, Member> members = new LinkedHashMap<>();
    private final Map<String, Card> cards = new LinkedHashMap<>();
    private final Map<String, Title> titles = new LinkedHashMap<>();
    private final Map<String, Copy> copies = new LinkedHashMap<>();
    private final Map<String, Copy> copiesByTag = new LinkedHashMap<>();
    private final Map<String, StaffRow> staffRows = new LinkedHashMap<>();
    private final Map<String, LoanRow> loans = new LinkedHashMap<>();
    private final Map<String, FineRow> fines = new LinkedHashMap<>();
    private final Map<String, TopupRow> topups = new LinkedHashMap<>();
    private final Map<String, Hold> holds = new LinkedHashMap<>(); // by ticketId
    private int nextTicket;
    private final List<PendingChallenge> challenges = new ArrayList<>();
    private final List<String> audit = new ArrayList<>();
    private long nextCard = 1;
    private long nextMember = 1;
    private boolean mailFails;
    private StaffSession session;
    private Instant authTime;
    // Read outside the monitor: the prompt blocks on a dialog the UI thread shows, and the UI thread may be waiting for
    // this object's monitor (currentStaff()).
    private volatile StepUpPrompt stepUp;

    /** How long a password entry stays fresh for the dangerous staff routes (API.md "Step-up"). */
    public static final Duration STEP_UP_WINDOW = Duration.ofMinutes(5);

    public FakeLibraryApi() {
        this(Clock.systemUTC());
    }

    public FakeLibraryApi(Clock clock) {
        this.clock = clock;
        seed("Nguyễn Văn An", "an.nguyen@shelftap.test", LocalDate.of(2004, 5, 17), "079204000101", "0912000101", "STUDENT");
        seed("Trần Thị Bình", "binh.tran@shelftap.test", LocalDate.of(2003, 9, 2), "079303000102", "0912000102", "STUDENT");
        seed("Lê Hoàng Cường", "cuong.le@shelftap.test", LocalDate.of(1985, 11, 20), "001085000103", "0912000103", "STAFF");
        seed("Phạm Thu Dung", "dung.pham@shelftap.test", LocalDate.of(1992, 3, 8), "031192000104", "0912000104");
        Member duc = seed("Võ Minh Đức", "duc.vo@shelftap.test", LocalDate.of(2005, 1, 25), "048205000105", "0912000105", "STUDENT");
        seedStaff();
        seedCatalog();
        // Wallet demo state: An has 20 000 đ (like the dev server's member), Dung's annual fee is already overdue with no
        // balance, so the UI can show MEMBERSHIP_FEE_DUE, then a top-up that pays the fee automatically.
        Member an = members.values().iterator().next();
        credit(an, 20_000, WalletTx.TOPUP_CASH, null);
        Member dung = members.values().stream().filter(m -> m.fullName.startsWith("Phạm")).findFirst().orElseThrow();
        dung.feePaidUntil = LocalDate.now(clock).minusDays(1);
        // One unpaid fine on a demo member so the UI can demonstrate fine payment and UNPAID_FINE blocking in fake mode.
        addUnpaidFine(duc.id, 5000);
        seedActivity();
    }

    private void seedStaff() {
        staffRow(LIBRARIAN_ID, LIBRARIAN_USERNAME, LIBRARIAN_PASSWORD, ROLE_LIBRARIAN);
        staffRow(ADMIN_ID, ADMIN_USERNAME, ADMIN_PASSWORD, ROLE_ADMIN);
    }

    private StaffRow staffRow(String id, String username, String password, String role) {
        StaffRow s = new StaffRow();
        s.staffId = id;
        s.username = username;
        s.password = password;
        s.role = role;
        s.createdAt = clock.instant();
        staffRows.put(id, s);
        return s;
    }

    /** A few loans and a paid fine in the past, so the reports and the fines list have rows in the demo. */
    private void seedActivity() {
        seedLoan("Lê", 24, 20, false); // overdue: due 6 days ago
        for (int copyNum : new int[] {12, 13, 14}) {
            seedLoan("Nguyễn", copyNum, 10, true);
        }
        seedLoan("Nguyễn", 1, 25, true);
        seedLoan("Trần", 12, 15, true);
        seedLoan("Trần", 15, 12, true);
        seedLoan("Phạm", 3, 8, true);
        FineRow paid = new FineRow();
        paid.fineId = UUID.randomUUID().toString();
        LoanRow late = seedLoan("Trần", 6, 40, true);
        paid.loanId = late.loanId;
        paid.memberId = late.memberId;
        paid.amountVnd = 3000;
        paid.assessedAt = late.returnedAt;
        paid.paidAt = late.returnedAt.plus(Duration.ofDays(1));
        fines.put(paid.fineId, paid);
    }

    private LoanRow seedLoan(String memberNamePrefix, int copyNum, int outDaysAgo, boolean returned) {
        Member m = members.values().stream().filter(x -> x.fullName.startsWith(memberNamePrefix)).findFirst().orElseThrow();
        LoanRow row = new LoanRow();
        row.loanId = UUID.randomUUID().toString();
        row.copy = copies.get(String.format("20000000-0000-0000-0000-%012x", copyNum));
        row.memberId = m.id;
        newTicket(row);
        row.outAt = clock.instant().minus(Duration.ofDays(outDaysAgo));
        row.dueAt = row.outAt.plus(Duration.ofDays(LOAN_DAYS));
        if (returned) {
            row.returnedAt = row.outAt.plus(Duration.ofDays(Math.min(outDaysAgo - 1, LOAN_DAYS + 1)));
        }
        loans.put(row.loanId, row);
        return row;
    }

    private Member seed(String name, String email, LocalDate dob, String cccd, String phone, String... discounts) {
        Member m = newMember(name, email, dob, cccd, phone, List.of(discounts));
        m.mustChangePassword = false;
        return m;
    }

    private void seedCatalog() {
        // title number -> {title, isbn, authors, subjects, copies}, mirroring V100__dev_catalog.sql
        String[][] t = {
            {"Truyện Kiều", "9786040000011", "Nguyễn Du", "Văn học;Thơ"},
            {"Dế Mèn phiêu lưu ký", "9786040000028", "Tô Hoài", "Văn học;Thiếu nhi"},
            {"Số đỏ", "9786040000035", "Vũ Trọng Phụng", "Văn học"},
            {"Tắt đèn", "9786040000042", "Ngô Tất Tố", "Văn học"},
            {"Lão Hạc", "9786040000059", "Nam Cao", "Văn học"},
            {"Chí Phèo", "9786040000066", "Nam Cao", "Văn học"},
            {"Clean Code", "9780132350884", "Robert C. Martin", "Lập trình"},
            {"Introduction to Algorithms", "9780262046305", "Thomas H. Cormen;Charles E. Leiserson", "Thuật toán"},
            {"The Pragmatic Programmer", "9780135957059", "David Thomas;Andrew Hunt", "Lập trình"},
            {"Designing Data-Intensive Applications", "9781449373320", "Martin Kleppmann", "Cơ sở dữ liệu"},
            {"Java Card Technology for Smart Cards", "9780201703290", "Zhiqun Chen", "Thẻ thông minh"},
            {"Applied Cryptography", "9781119096726", "Bruce Schneier", "Bảo mật"},
            {"Android Programming: The Big Nerd Ranch Guide", "9780137645541", "Bill Phillips", "Lập trình;Di động"},
        };
        for (int i = 0; i < t.length; i++) {
            Title title = new Title();
            title.titleId = String.format("10000000-0000-0000-0000-%012x", i + 1);
            title.title = t[i][0];
            title.isbn = t[i][1];
            title.authors = List.of(t[i][2].split(";"));
            title.subjects = List.of(t[i][3].split(";"));
            titles.put(title.titleId, title);
        }
        int[] titleOfCopy = {1, 1, 2, 2, 2, 3, 3, 4, 5, 6, 6, 7, 7, 7, 8, 8, 9, 10, 10, 11, 12, 12, 13, 13};
        for (int n = 1; n <= titleOfCopy.length; n++) {
            seedCopy(n, titleOfCopy[n - 1], n != 11); // copy 11 is WITHDRAWN in V100__dev_catalog.sql
        }
    }

    private void seedCopy(int n, int titleNum, boolean lendable) {
        Copy c = new Copy();
        c.copyId = String.format("20000000-0000-0000-0000-%012x", n);
        c.titleId = String.format("10000000-0000-0000-0000-%012x", titleNum);
        c.title = titles.get(c.titleId).title;
        c.barcode = String.format("SHELF-%04d", n);
        c.tagId = String.format("0000000000%02X04E0", n);
        c.shelf = "K" + (titleNum <= 6 ? "1" : "2") + "-" + (char) ('A' + (n % 4));
        c.status = lendable ? "LENDABLE" : "WITHDRAWN";
        copies.put(c.copyId, c);
        copiesByTag.put(c.tagId, c);
    }

    private Member newMember(String name, String email, LocalDate dob, String cccd, String phone, List<String> discounts) {
        Member m = new Member();
        m.id = new UUID(0x5EED_0000_0000_4000L, 0x8000_0000_0000_0000L | nextMember++).toString();
        m.fullName = name;
        m.email = email;
        m.dateOfBirth = dob;
        m.cccd = cccd;
        m.phone = phone;
        m.discounts = Set.copyOf(discounts);
        m.createdAt = clock.instant();
        // First year is paid at desk registration (API.md): fee_paid_until = created_at + 1 year.
        m.feePaidUntil = LocalDate.ofInstant(m.createdAt, clock.getZone()).plusYears(1);
        members.put(m.id, m);
        return m;
    }

    // ---- Auth ----

    @Override
    public synchronized void login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            throw new ApiException(401, "INVALID_CREDENTIALS"); // same as HttpLibraryApi: never says which field
        }
        StaffRow staff = staffRows.values().stream()
                .filter(s -> s.username.equals(username.strip()) && s.password.equals(password) && s.active)
                .findFirst().orElse(null);
        if (staff == null) {
            throw new ApiException(401, "INVALID_CREDENTIALS");
        }
        session = new StaffSession(staff.username, staff.staffId, staff.role);
        authTime = clock.instant();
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
    public synchronized CreatedMember createMember(NewMember n) {
        requireLogin();
        if (n == null || blank(n.fullName()) || n.fullName().length() > 100 || blank(n.email()) || !n.email().contains("@")
                || n.dateOfBirth() == null || !n.dateOfBirth().isBefore(LocalDate.now(clock))
                || n.cccd() == null || !CCCD.matcher(n.cccd()).matches()
                || n.phone() == null || !PHONE.matcher(n.phone()).matches()
                || n.discounts() == null || !DISCOUNTS.containsAll(n.discounts())
                || n.initialPassword() == null || n.initialPassword().length() < 8 || n.initialPassword().length() > 128) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        String email = n.email().strip().toLowerCase(Locale.ROOT);
        boolean taken = members.values().stream()
                .anyMatch(m -> m.email.equalsIgnoreCase(email) || n.cccd().equals(m.cccd));
        if (taken) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Member m = newMember(n.fullName().strip(), email, n.dateOfBirth(), n.cccd(), n.phone(), n.discounts());
        audit.add("MEMBER_REGISTER " + m.id + " OK");
        return new CreatedMember(m.id, !mailFails);
    }

    /** Makes the next account creations report {@code emailSent == false}, like a server whose mail provider is down. */
    public synchronized void setMailFails(boolean fails) {
        mailFails = fails;
    }

    /**
     * Adds a member as the app's self-registration would: no date of birth, CCCD or phone, identity not verified. The
     * desk fills the profile later with {@link #updateMember}.
     */
    public synchronized MemberSummary addSelfRegisteredMember(String name, String email) {
        Member m = newMember(name, email.strip().toLowerCase(Locale.ROOT), null, null, null, List.of());
        m.identityVerified = false;
        return summary(m);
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
                        || (CCCD.matcher(query).matches() && query.equals(m.cccd))
                        || m.fullName.toLowerCase(Locale.ROOT).contains(needle)
                        || m.email.toLowerCase(Locale.ROOT).contains(needle)
                        || (m.phone != null && m.phone.contains(needle)))
                .sorted(Comparator.comparing((Member m) -> m.fullName).thenComparing(m -> m.id))
                .toList();
        int from = (int) Math.min((long) page * pageSize, hits.size());
        int to = Math.min(from + pageSize, hits.size());
        List<MemberSummary> items = hits.subList(from, to).stream()
                .map(FakeLibraryApi::summary)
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
        return new MemberDetail(m.id, m.fullName, m.email, m.dateOfBirth, m.cccd, m.phone, memberType(m), m.status,
                m.mustChangePassword, m.createdAt, list, m.identityVerified, List.copyOf(new TreeSet<>(m.discounts)));
    }

    private static MemberSummary summary(Member m) {
        return new MemberSummary(m.id, m.fullName, m.email, memberType(m), m.status,
                m.cccd == null ? null : "********" + m.cccd.substring(m.cccd.length() - 4), m.identityVerified,
                List.copyOf(new TreeSet<>(m.discounts)));
    }

    /** The deprecated value the server still derives from the biggest discount (the card profile carries it). */
    private static String memberType(Member m) {
        return m.discounts.contains("STAFF") ? "STAFF" : m.discounts.contains("STUDENT") ? "STUDENT" : "PUBLIC";
    }

    @Override
    public IssuedCard createCard(String memberId) {
        ensureFresh(false);
        return createCardLocked(memberId);
    }

    private synchronized IssuedCard createCardLocked(String memberId) {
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
    public void registerPublicKey(String cardId, RSAPublicKey key) {
        ensureFresh(false);
        registerPublicKeyLocked(cardId, key);
    }

    private synchronized void registerPublicKeyLocked(String cardId, RSAPublicKey key) {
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
        return checkoutFor(memberId, tagId);
    }

    @Override
    public synchronized ReturnResult deskReturn(String tagId) {
        requireLogin();
        return returnFor(tagId, null);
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
    public Wallet cashTopup(String memberId, long amountVnd) {
        ensureFresh(false);
        return cashTopupLocked(memberId, amountVnd);
    }

    private synchronized Wallet cashTopupLocked(String memberId, long amountVnd) {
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

    // ---- Staff identity, catalog, fines, reports, staff accounts ----

    @Override
    public synchronized StaffMe staffMe() {
        requireLoginAny();
        StaffRow me = staffRows.get(session.staffId());
        return new StaffMe(session.staffId(), session.username(), me.email, session.role(), me.mustChange);
    }

    @Override
    public synchronized MemberDetail updateMember(String memberId, MemberEdit e) {
        requireLogin();
        Member m = findMember(memberId);
        if (e == null || blank(e.fullName()) || e.fullName().strip().length() > 100 || blank(e.email())
                || !e.email().contains("@") || e.dateOfBirth() == null || !e.dateOfBirth().isBefore(LocalDate.now(clock))
                || e.cccd() == null || !CCCD.matcher(e.cccd()).matches()
                || e.phone() == null || !PHONE.matcher(e.phone()).matches() || e.discounts() == null || !DISCOUNTS.containsAll(e.discounts())) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        String email = e.email().strip().toLowerCase(Locale.ROOT);
        boolean taken = members.values().stream()
                .anyMatch(o -> o != m && (o.email.equalsIgnoreCase(email) || e.cccd().equals(o.cccd)));
        if (taken) {
            throw new ApiException(409, "CONFLICT");
        }
        m.fullName = e.fullName().strip();
        m.email = email;
        m.dateOfBirth = e.dateOfBirth();
        m.cccd = e.cccd();
        m.phone = e.phone();
        m.discounts = Set.copyOf(e.discounts());
        m.identityVerified = true; // the desk has the person and their ID card in front of it
        audit.add("MEMBER_EDIT " + m.id + " OK");
        return member(m.id);
    }

    @Override
    public synchronized void setMemberStatus(String memberId, String status) {
        requireLogin();
        Member m = findMember(memberId);
        if (status == null || !MEMBER_STATUSES.contains(status)) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        m.status = status;
        audit.add("MEMBER_STATUS " + m.id + " OK");
    }

    @Override
    public synchronized Page<TitleSummary> searchTitles(String q, int page, int size) {
        requireLogin();
        String needle = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        if (page < 0 || size < 1) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        int pageSize = Math.min(size, 50);
        List<Title> hits = titles.values().stream()
                .filter(t -> needle.isEmpty() || t.title.toLowerCase(Locale.ROOT).contains(needle)
                        || t.isbn.contains(needle)
                        || t.authors.stream().anyMatch(a -> a.toLowerCase(Locale.ROOT).contains(needle))
                        || t.subjects.stream().anyMatch(s -> s.toLowerCase(Locale.ROOT).contains(needle)))
                .sorted(Comparator.comparing((Title t) -> t.title).thenComparing(t -> t.titleId))
                .toList();
        int from = (int) Math.min((long) page * pageSize, hits.size());
        List<TitleSummary> items = hits.subList(from, Math.min(from + pageSize, hits.size())).stream()
                .map(t -> new TitleSummary(t.titleId, t.isbn, t.title, t.authors, t.subjects, t.coverUrl, available(t)))
                .toList();
        return new Page<>(items, page, pageSize, hits.size());
    }

    @Override
    public synchronized TitleDetail createTitle(TitleInput in) {
        requireLogin();
        checkTitle(in);
        if (titles.values().stream().anyMatch(t -> t.isbn.equalsIgnoreCase(in.isbn().strip()))) {
            throw new ApiException(409, "CONFLICT");
        }
        Title t = new Title();
        t.titleId = UUID.randomUUID().toString();
        titles.put(t.titleId, t);
        fill(t, in);
        audit.add("TITLE_CREATE " + t.titleId + " OK");
        return detail(t);
    }

    @Override
    public synchronized TitleDetail updateTitle(String titleId, TitleInput in) {
        requireLogin();
        Title t = findTitle(titleId);
        checkTitle(in);
        if (titles.values().stream().anyMatch(o -> o != t && o.isbn.equalsIgnoreCase(in.isbn().strip()))) {
            throw new ApiException(409, "CONFLICT");
        }
        fill(t, in);
        copies.values().stream().filter(c -> c.titleId.equals(t.titleId)).forEach(c -> c.title = t.title);
        audit.add("TITLE_EDIT " + t.titleId + " OK");
        return detail(t);
    }

    @Override
    public synchronized void deleteTitle(String titleId) {
        requireLogin();
        Title t = findTitle(titleId);
        if (copies.values().stream().anyMatch(c -> c.titleId.equals(t.titleId))) {
            throw new ApiException(409, "CONFLICT");
        }
        titles.remove(t.titleId);
        audit.add("TITLE_DELETE " + t.titleId + " OK");
    }

    @Override
    public synchronized List<CopyItem> titleCopies(String titleId) {
        requireLogin();
        Title t = findTitle(titleId);
        return copies.values().stream().filter(c -> c.titleId.equals(t.titleId))
                .sorted(Comparator.comparing((Copy c) -> c.barcode))
                .map(this::toItem).toList();
    }

    @Override
    public synchronized CopyItem createCopy(String titleId, CopyInput in) {
        requireLogin();
        Title t = findTitle(titleId);
        Copy c = new Copy();
        c.copyId = UUID.randomUUID().toString();
        c.titleId = t.titleId;
        c.title = t.title;
        applyCopy(c, in, "LENDABLE");
        copies.put(c.copyId, c);
        if (c.tagId != null) {
            copiesByTag.put(c.tagId, c);
        }
        audit.add("COPY_CREATE " + c.copyId + " OK");
        return toItem(c);
    }

    @Override
    public synchronized CopyItem updateCopy(String copyId, CopyInput in) {
        requireLogin();
        Copy c = copies.get(uuid(copyId));
        if (c == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (in == null || !COPY_STATUSES.contains(in.status())) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        if (!"LENDABLE".equals(in.status()) && onLoan(c)) {
            throw new ApiException(409, "CONFLICT");
        }
        boolean turnedUp = "LOST".equals(c.status) && "LENDABLE".equals(in.status());
        if (c.tagId != null) {
            copiesByTag.remove(c.tagId);
        }
        try {
            applyCopy(c, in, in.status());
        } finally {
            if (c.tagId != null) {
                copiesByTag.put(c.tagId, c);
            }
        }
        if (turnedUp) {
            found(c);
        }
        audit.add("COPY_EDIT " + c.copyId + " OK");
        return toItem(c);
    }

    @Override
    public synchronized Page<FineEntry> fines(String status, int page, int size) {
        requireLogin();
        if (page < 0 || size < 1 || !FINE_FILTERS.contains(status)) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        int pageSize = Math.min(size, 50);
        List<FineRow> hits = fines.values().stream()
                .filter(f -> "ALL".equals(status) || ("UNPAID".equals(status) == (f.paidAt == null)))
                .sorted(Comparator.comparing((FineRow f) -> f.paidAt != null).thenComparing(f -> f.assessedAt,
                        Comparator.reverseOrder()))
                .toList();
        int from = (int) Math.min((long) page * pageSize, hits.size());
        List<FineEntry> items = hits.subList(from, Math.min(from + pageSize, hits.size())).stream().map(f -> {
            Member m = members.get(f.memberId);
            LoanRow loan = f.loanId == null ? null : loans.get(f.loanId);
            return new FineEntry(f.fineId, f.loanId, m == null ? null : m.id, m == null ? null : m.fullName,
                    loan == null ? null : loan.copy.title, f.amountVnd, f.paidAt, f.kind);
        }).toList();
        audit.add("FINES_VIEW " + status + " OK");
        return new Page<>(items, page, pageSize, hits.size());
    }

    @Override
    public synchronized List<HoldRow> deskHolds() {
        requireLogin();
        audit.add("HOLDS_VIEW holds OK");
        return holds.values().stream().map(h -> new HoldRow(h.reservationId, h.copy.titleId, h.copy.title, h.copy.copyId,
                h.copy.barcode, h.copy.shelf, h.memberId, members.get(h.memberId).fullName, h.readyAt, holdUntil(h), false))
                .toList();
    }

    // ---- Tickets and the lost/damaged decision ----

    @Override
    public synchronized List<Ticket> deskTickets(String memberId, String status) {
        requireLogin();
        String id = findMember(memberId).id;
        audit.add("TICKETS_VIEW " + id + " OK");
        if ("READY".equals(status)) {
            return holds.values().stream().filter(h -> h.memberId.equals(id)).map(this::ticket).toList();
        }
        if ("BORROWED".equals(status)) {
            return loans.values().stream().filter(l -> id.equals(l.memberId) && l.returnedAt == null).map(this::ticket).toList();
        }
        throw new ApiException(400, "VALIDATION_FAILED"); // the desktop asks for no other status
    }

    @Override
    public synchronized Ticket handOver(String ticketId) {
        requireLogin();
        String id = uuid(ticketId);
        Hold h = holds.get(id);
        if (h == null) {
            boolean lent = loans.values().stream().anyMatch(l -> id.equals(l.ticketId));
            throw new ApiException(lent ? 409 : 404, lent ? "CONFLICT" : "NOT_FOUND");
        }
        lend(findMember(h.memberId), h.copy, id);
        return ticket(loans.values().stream().filter(l -> id.equals(l.ticketId)).findFirst().orElseThrow());
    }

    @Override
    public synchronized ResolveResult resolveTicket(String ticketId, String outcome, Long chargeVnd) {
        requireLogin();
        String id = uuid(ticketId);
        if (outcome == null || !OUTCOMES.contains(outcome)
                || (chargeVnd != null && (chargeVnd < 0 || chargeVnd > MAX_CHARGE_VND))) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        LoanRow row = loans.values().stream().filter(l -> id.equals(l.ticketId)).findFirst().orElse(null);
        if (row == null && !holds.containsKey(id)) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (row == null || row.returnedAt != null) {
            throw new ApiException(409, "CONFLICT");
        }
        audit.add("TICKET_RESOLVE " + id + " " + outcome);
        if ("DISMISS".equals(outcome)) {
            row.report = null;
            return new ResolveResult(ticket(row), null, null, false, null);
        }
        boolean lost = "LOST".equals(outcome);
        // A book the member reported lost stops running up overdue days at the report.
        Instant lateUntil = lost && row.report != null && "MEMBER".equals(row.report.source())
                ? row.report.reportedAt() : clock.instant();
        Fine overdue = closeLoan(row, lateUntil);
        if (lost) {
            row.copy.status = "LOST";
            row.closedAsLost = true;
        } else if ("DAMAGED_MAJOR".equals(outcome)) {
            row.copy.status = "WITHDRAWN";
        }
        long amount = chargeVnd != null ? chargeVnd : "DAMAGED_MINOR".equals(outcome) ? minorCharge() : REPLACEMENT_VND;
        Fine charge = amount > 0 ? toFine(addFine(row, Math.toIntExact(amount), lost ? "LOST" : "DAMAGED")) : null;
        return new ResolveResult(ticket(row), charge, overdue, false, null); // no waiting queue here: never held
    }

    /** A READY reservation, as if the member had reserved and a copy came free; returns the ticket code. */
    public synchronized String addReadyReservation(String memberId, String titleId) {
        Member m = findMember(memberId);
        Title t = findTitle(titleId);
        Copy copy = copies.values().stream()
                .filter(c -> c.titleId.equals(t.titleId) && "LENDABLE".equals(c.status) && !onLoan(c) && holdOf(c) == null)
                .findFirst().orElseThrow(() -> new ApiException(409, "COPY_NOT_AVAILABLE"));
        Hold h = new Hold();
        h.reservationId = UUID.randomUUID().toString();
        h.ticketId = UUID.randomUUID().toString();
        h.ticketCode = nextTicketCode();
        h.memberId = m.id;
        h.copy = copy;
        h.readyAt = clock.instant();
        holds.put(h.ticketId, h);
        return h.ticketCode;
    }

    /** A lost or damaged report on an open loan, as the member's app ({@code MEMBER}) or the server ({@code SYSTEM}) opens it. */
    public synchronized void addReport(String loanId, String kind, String source) {
        LoanRow row = loans.get(uuid(loanId));
        if (row == null || row.returnedAt != null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        row.report = new Ticket.Report(kind, source, clock.instant());
    }

    synchronized List<Reservation> reservationsFor(String memberId) {
        findMember(memberId);
        return holds.values().stream().filter(h -> h.memberId.equals(memberId))
                .map(h -> new Reservation(h.reservationId, h.copy.titleId, h.copy.title, "READY", holdUntil(h), h.ticketCode))
                .toList();
    }

    private static Instant holdUntil(Hold h) {
        return h.readyAt.plus(Duration.ofDays(3));
    }

    private Hold holdOf(Copy c) {
        return holds.values().stream().filter(h -> h.copy == c).findFirst().orElse(null);
    }

    private String nextTicketCode() {
        return String.format("PM-%06d", ++nextTicket);
    }

    private void newTicket(LoanRow row) {
        row.ticketId = UUID.randomUUID().toString();
        row.ticketCode = nextTicketCode();
    }

    private static long minorCharge() {
        return (REPLACEMENT_VND * MINOR_DAMAGE_PERCENT / 100 + 500) / 1000 * 1000;
    }

    private Ticket ticket(Hold h) {
        return new Ticket(h.ticketId, h.ticketCode, "READY", h.memberId, h.copy.titleId, h.copy.title, h.copy.barcode,
                null, holdUntil(h), null, null);
    }

    private Ticket ticket(LoanRow r) {
        boolean open = r.returnedAt == null;
        return new Ticket(r.ticketId, r.ticketCode, open ? "BORROWED" : r.closedAsLost ? "LOST" : "RETURNED",
                open ? r.memberId : null, r.copy.titleId, r.copy.title, r.copy.barcode, r.loanId, null,
                open ? r.report : null,
                open ? new Ticket.Charges(REPLACEMENT_VND, REPLACEMENT_VND, minorCharge()) : null);
    }

    /** A lost copy turned up: an unpaid LOST charge is dropped, a paid one goes back to the member's balance, once. */
    private void found(Copy c) {
        LoanRow last = loans.values().stream().filter(l -> l.copy == c && l.closedAsLost)
                .reduce((first, second) -> second).orElse(null);
        if (last == null) {
            return;
        }
        last.closedAsLost = false;
        fines.values().stream().filter(f -> last.loanId.equals(f.loanId) && "LOST".equals(f.kind)).findFirst().ifPresent(f -> {
            if (f.paidAt == null) {
                fines.remove(f.fineId);
            } else {
                credit(members.get(f.memberId), f.amountVnd, WalletTx.CHARGE_REFUND, f.fineId);
            }
        });
    }

    @Override
    public synchronized List<OverdueRow> overdueReport() {
        requireLogin();
        Instant now = clock.instant();
        audit.add("REPORT_VIEW overdue OK");
        return loans.values().stream().filter(l -> l.returnedAt == null && now.isAfter(l.dueAt))
                .sorted(Comparator.comparing((LoanRow l) -> l.dueAt))
                .map(l -> new OverdueRow(l.loanId, l.memberId, members.get(l.memberId).fullName, l.copy.title,
                        l.copy.barcode, l.dueAt, (int) ((Duration.between(l.dueAt, now).toSeconds() + 86_399) / 86_400)))
                .toList();
    }

    @Override
    public synchronized List<PopularRow> popularReport(int days, int limit) {
        requireLogin();
        Map<String, Long> counts = new LinkedHashMap<>();
        recentLoans(days, limit).forEach(l -> counts.merge(l.copy.titleId, 1L, Long::sum));
        audit.add("REPORT_VIEW popular OK");
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .map(e -> new PopularRow(e.getKey(), titles.get(e.getKey()).title, e.getValue())).toList();
    }

    @Override
    public synchronized List<ActiveRow> activeMembersReport(int days, int limit) {
        requireLogin();
        Map<String, Long> counts = new LinkedHashMap<>();
        recentLoans(days, limit).forEach(l -> counts.merge(l.memberId, 1L, Long::sum));
        audit.add("REPORT_VIEW active-members OK");
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .map(e -> new ActiveRow(e.getKey(), members.get(e.getKey()).fullName, e.getValue())).toList();
    }

    @Override
    public synchronized Policy policy() {
        requireLogin();
        return new Policy(LOAN_DAYS, MAX_LOANS, MAX_RENEWALS, FINE_PER_DAY_VND, ANNUAL_FEE_BASE_VND, DISCOUNT_PERCENT,
                Map.of("STUDENT", 50_000L, "STAFF", 0L, "PUBLIC", ANNUAL_FEE_BASE_VND));
    }

    @Override
    public synchronized List<StaffItem> staff() {
        requireAdmin();
        return staffRows.values().stream().sorted(Comparator.comparing((StaffRow s) -> s.username))
                .map(FakeLibraryApi::toItem).toList();
    }

    @Override
    public StaffItem createStaff(String username, String email, String password, String role) {
        ensureFresh(true);
        return createStaffLocked(username, email, password, role);
    }

    private synchronized StaffItem createStaffLocked(String username, String email, String password, String role) {
        requireAdmin();
        String name = username == null ? "" : username.strip();
        String mail = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(name).matches() || !STAFF_ROLES.contains(role) || !EMAIL.matcher(mail).matches()
                || mail.length() > 254) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        checkStaffPassword(password);
        if (staffRows.values().stream().anyMatch(s -> s.username.equalsIgnoreCase(name)
                || mail.equalsIgnoreCase(s.email))) {
            throw new ApiException(409, "CONFLICT");
        }
        StaffRow s = staffRow(UUID.randomUUID().toString(), name, password, role);
        s.email = mail;
        s.mustChange = true; // like the server: the person chooses a password of their own at the first login
        audit.add("STAFF_CREATE " + s.staffId + " OK");
        StaffItem item = toItem(s);
        return new StaffItem(item.staffId(), item.username(), item.email(), item.role(), item.active(), item.createdAt(),
                !mailFails);
    }

    @Override
    public StaffItem updateStaff(String staffId, String role, boolean active) {
        ensureFresh(true);
        return updateStaffLocked(staffId, role, active);
    }

    private synchronized StaffItem updateStaffLocked(String staffId, String role, boolean active) {
        requireAdmin();
        StaffRow s = staffRows.get(uuid(staffId));
        if (s == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        if (!STAFF_ROLES.contains(role)) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        if (s.staffId.equals(session.staffId()) && (!active || !ROLE_ADMIN.equals(role))) {
            throw new ApiException(409, "CONFLICT"); // an admin cannot lock itself out
        }
        s.role = role;
        s.active = active;
        audit.add("STAFF_EDIT " + s.staffId + " OK");
        return toItem(s);
    }

    @Override
    public void resetStaffPassword(String staffId, String password) {
        ensureFresh(true);
        resetStaffPasswordLocked(staffId, password);
    }

    private synchronized void resetStaffPasswordLocked(String staffId, String password) {
        requireAdmin();
        StaffRow s = staffRows.get(uuid(staffId));
        if (s == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        checkStaffPassword(password);
        s.password = password;
        s.mustChange = true;
        audit.add("STAFF_PASSWORD " + s.staffId + " OK");
        if (s.staffId.equals(session.staffId())) {
            session = null; // like the server: resetting its own password ends the caller's session too
        }
    }

    private static void checkStaffPassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 128) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
    }

    private static StaffItem toItem(StaffRow s) {
        return new StaffItem(s.staffId, s.username, s.email, s.role, s.active, s.createdAt, false);
    }

    private List<LoanRow> recentLoans(int days, int limit) {
        if (days < 1 || days > 365 || limit < 1 || limit > 100) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Instant since = clock.instant().minus(Duration.ofDays(days));
        return loans.values().stream().filter(l -> !l.outAt.isBefore(since)).toList();
    }

    private static void checkTitle(TitleInput in) {
        if (in == null || blank(in.isbn()) || !ISBN.matcher(in.isbn().strip()).matches() || blank(in.title())
                || in.title().strip().length() > 300 || in.authors().isEmpty() || in.authors().size() > 20
                || in.authors().stream().anyMatch(a -> blank(a) || a.length() > 200)
                || in.subjects().size() > 20 || in.subjects().stream().anyMatch(s -> s.length() > 100)
                || (!blank(in.coverUrl()) && !in.coverUrl().strip().matches("(?i)https://\\S+"))) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
    }

    private static void fill(Title t, TitleInput in) {
        t.isbn = in.isbn().strip().toUpperCase(Locale.ROOT);
        t.title = in.title().strip();
        t.authors = in.authors().stream().map(String::strip).toList();
        t.subjects = in.subjects().stream().filter(s -> !blank(s)).map(String::strip).toList();
        t.coverUrl = blank(in.coverUrl()) ? null : in.coverUrl().strip();
    }

    /** Sets barcode, tag and shelf of {@code c} from {@code in}, rejecting duplicates of other copies. */
    private void applyCopy(Copy c, CopyInput in, String status) {
        if (in == null || blank(in.barcode()) || in.barcode().strip().length() > 40) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        String barcode = in.barcode().strip();
        String tag = blank(in.tagId()) ? null : tagId(in.tagId());
        if (copies.values().stream().anyMatch(o -> o != c && o.barcode.equals(barcode))
                || (tag != null && copiesByTag.get(tag) != null && copiesByTag.get(tag) != c)) {
            throw new ApiException(409, "CONFLICT");
        }
        c.barcode = barcode;
        c.tagId = tag;
        c.shelf = blank(in.shelf()) ? null : in.shelf().strip();
        c.status = status;
    }

    private boolean onLoan(Copy c) {
        return loans.values().stream().anyMatch(l -> l.copy == c && l.returnedAt == null);
    }

    private int available(Title t) {
        return (int) copies.values().stream()
                .filter(c -> c.titleId.equals(t.titleId) && "LENDABLE".equals(c.status) && !onLoan(c) && holdOf(c) == null).count();
    }

    private TitleDetail detail(Title t) {
        int total = (int) copies.values().stream().filter(c -> c.titleId.equals(t.titleId)).count();
        return new TitleDetail(t.titleId, t.isbn, t.title, t.authors, t.subjects, t.coverUrl, available(t), total);
    }

    private CopyItem toItem(Copy c) {
        return new CopyItem(c.copyId, c.titleId, c.barcode, c.tagId, c.shelf, c.status, onLoan(c));
    }

    private Title findTitle(String titleId) {
        Title t = titles.get(uuid(titleId));
        if (t == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        return t;
    }

    private void requireAdmin() {
        requireLogin();
        if (!ROLE_ADMIN.equals(session.role())) {
            throw new ApiException(403, "FORBIDDEN");
        }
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

    synchronized String authenticateCard(String cardId, byte[] nonce, byte[] signature, boolean pinBound) {
        String id = cardId(cardId);
        Card c = verifiedCard(id, nonce, signature, pinBound);
        if (!pinBound) {
            // Like the server (SEC-119): a plain tap logs in only on a phone with a password login, and the desktop has none.
            audit.add("CARD_AUTH " + id + " DENIED_UNTRUSTED_DEVICE");
            throw new ApiException(403, "DEVICE_NOT_TRUSTED");
        }
        audit.add("CARD_AUTH " + id + " OK");
        chargeIfDue(findMember(c.memberId));
        return c.memberId;
    }

    /** The card's checks shared by a login and a blocked report: card ACTIVE, challenge unspent, signature of the right kind. */
    private Card verifiedCard(String id, byte[] nonce, byte[] signature, boolean pinBound) {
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
        if (!verifyRsaSignature(id, nonce, signature, c.modulus, c.exponent, pinBound)) {
            audit.add("CARD_AUTH " + id + " FAILED");
            throw new ApiException(401, "CARD_AUTH_FAILED");
        }
        return c;
    }

    synchronized Me memberMe(String memberId) {
        Member m = findMember(memberId);
        return new Me(m.id, m.fullName, m.email, memberType(m), m.status, m.historyEnabled, m.mustChangePassword,
                m.balanceVnd, m.feePaidUntil, annualFee(m));
    }

    /** {@code POST /api/cards/{cardId}/blocked}: the card's plain signature over a fresh nonce, no session. */
    synchronized void blockCardByCard(String cardId, byte[] nonce, byte[] signature) {
        Card c = verifiedCard(cardId(cardId), nonce, signature, false);
        c.status = CARD_BLOCKED;
        audit.add("CARD_STATUS " + c.cardId + " OK_BY_CARD");
    }

    synchronized Wallet walletFor(String memberId) {
        return walletOf(findMember(memberId));
    }

    synchronized Topup createTopupFor(String memberId, long amountVnd) {
        Member m = findMember(memberId);
        if (amountVnd < MIN_TOPUP_VND || amountVnd > MAX_TOPUP_VND) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        return toTopup(newTopup(m, amountVnd));
    }

    private TopupRow newTopup(Member m, long amountVnd) {
        TopupRow t = new TopupRow();
        t.topupId = UUID.randomUUID().toString();
        t.memberId = m.id;
        t.amountVnd = amountVnd;
        t.expiresAt = clock.instant().plus(TOPUP_VALID);
        topups.put(t.topupId, t);
        audit.add("WALLET_QR_TOPUP " + t.topupId + " CREATED");
        return t;
    }

    synchronized Topup topupFor(String memberId, String topupId) {
        TopupRow t = topups.get(uuid(topupId));
        if (t == null || !t.memberId.equals(memberId)) {
            throw new ApiException(404, "NOT_FOUND");
        }
        return toTopup(t);
    }

    /**
     * Dev callback: the bank says the transfer arrived. Idempotent; an expired top-up cannot be confirmed. Only its owner
     * may (another member's top-up reads as unknown).
     */
    synchronized Topup confirmTopupFor(String memberId, String topupId) {
        TopupRow t = topups.get(uuid(topupId));
        if (t == null || !t.memberId.equals(memberId)) {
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
        if (t.settle) {
            payOwed(m);
        } else {
            chargeIfDue(m);
        }
        return toTopup(t);
    }

    // ---- Bills ----

    synchronized Bills billsFor(String memberId) {
        Member m = findMember(memberId);
        List<Bills.Bill> items = new ArrayList<>();
        long fee = annualFee(m);
        if (feeDue(m) && fee > 0) {
            int off = discountPercent(m);
            items.add(new Bills.Bill("ANNUAL_FEE", null, null, null, fee, off > 0 ? (int) ANNUAL_FEE_BASE_VND : null,
                    off > 0 ? off : null, m.feePaidUntil));
        }
        for (FineRow f : unpaid(m)) {
            LoanRow loan = f.loanId == null ? null : loans.get(f.loanId);
            items.add(new Bills.Bill("FINE", f.kind, f.fineId, loan == null ? null : loan.copy.title, f.amountVnd, null, null,
                    LocalDate.ofInstant(f.assessedAt, clock.getZone())));
        }
        long total = items.stream().mapToLong(Bills.Bill::amountVnd).sum();
        return new Bills(items, total, m.balanceVnd, Math.max(0, total - m.balanceVnd));
    }

    synchronized Bills payBillsFor(String memberId) {
        if (billsFor(memberId).shortfallVnd() > 0) {
            audit.add("BILLS_PAY " + memberId + " DENIED_INSUFFICIENT_BALANCE");
            throw new ApiException(409, "INSUFFICIENT_BALANCE");
        }
        payOwed(findMember(memberId));
        return billsFor(memberId);
    }

    synchronized Topup createSettleTopupFor(String memberId) {
        long shortfall = billsFor(memberId).shortfallVnd();
        if (shortfall <= 0) {
            throw new ApiException(409, "CONFLICT");
        }
        TopupRow t = newTopup(findMember(memberId), shortfall);
        t.settle = true;
        return toTopup(t);
    }

    /** The annual fee first, then the fines oldest first, as far as the balance goes. */
    private void payOwed(Member m) {
        chargeIfDue(m);
        for (FineRow f : unpaid(m)) {
            if (m.balanceVnd < f.amountVnd) {
                break;
            }
            debit(m, f.amountVnd, WalletTx.FINE_PAYMENT, f.fineId);
            f.paidAt = clock.instant();
            audit.add("FINE_PAY " + f.fineId + " OK_BALANCE");
        }
    }

    private List<FineRow> unpaid(Member m) {
        return fines.values().stream().filter(f -> m.id.equals(f.memberId) && f.paidAt == null)
                .sorted(Comparator.comparing((FineRow f) -> f.assessedAt)).toList();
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

    private static int discountPercent(Member m) {
        return m.discounts.stream().mapToInt(DISCOUNT_PERCENT::get).max().orElse(0);
    }

    private static long annualFee(Member m) {
        return ANNUAL_FEE_BASE_VND * (100 - discountPercent(m)) / 100;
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

    synchronized Loan checkoutFor(String memberId, String tagId) {
        String tag = tagId(tagId);
        Member m = findMember(memberId);
        Copy copy = copiesByTag.get(tag);
        if (copy == null) {
            audit.add("LOAN_OUT " + tag + " DENIED_NOT_FOUND");
            throw new ApiException(404, "NOT_FOUND");
        }
        return lend(m, copy, tag);
    }

    /** The checkout rules; {@code target} is what the audit row of a refusal names. */
    private Loan lend(Member m, Copy copy, String tag) {
        boolean alreadyOut = loans.values().stream()
                .anyMatch(l -> l.copy.copyId.equals(copy.copyId) && l.returnedAt == null);
        if (!"LENDABLE".equals(copy.status) || alreadyOut) {
            audit.add("LOAN_OUT " + tag + " DENIED_COPY_NOT_AVAILABLE");
            throw new ApiException(409, "COPY_NOT_AVAILABLE");
        }
        Hold held = holdOf(copy);
        if (held != null && !held.memberId.equals(m.id)) {
            audit.add("LOAN_OUT " + tag + " DENIED_RESERVED_BY_OTHER");
            throw new ApiException(409, "RESERVED_BY_OTHER");
        }
        if (!"ACTIVE".equals(m.status)) {
            audit.add("LOAN_OUT " + tag + " DENIED_FORBIDDEN");
            throw new ApiException(403, "FORBIDDEN");
        }
        if (feeDue(m) && annualFee(m) > 0) { // like the server: a zero fee (STAFF) never blocks a loan
            audit.add("LOAN_OUT " + tag + " DENIED_MEMBERSHIP_FEE_DUE");
            throw new ApiException(409, "MEMBERSHIP_FEE_DUE");
        }
        boolean hasUnpaidFine = fines.values().stream()
                .anyMatch(f -> m.id.equals(f.memberId) && f.paidAt == null);
        if (hasUnpaidFine) {
            audit.add("LOAN_OUT " + tag + " DENIED_UNPAID_FINE");
            throw new ApiException(409, "UNPAID_FINE");
        }
        Instant checkedAt = clock.instant();
        boolean hasOverdue = loans.values().stream()
                .anyMatch(l -> m.id.equals(l.memberId) && l.returnedAt == null && l.dueAt.isBefore(checkedAt));
        if (hasOverdue) {
            audit.add("LOAN_OUT " + tag + " DENIED_OVERDUE_LOAN");
            throw new ApiException(409, "OVERDUE_LOAN");
        }
        long openCount = loans.values().stream()
                .filter(l -> m.id.equals(l.memberId) && l.returnedAt == null)
                .count();
        if (openCount >= MAX_LOANS) {
            audit.add("LOAN_OUT " + tag + " DENIED_LOAN_LIMIT_REACHED");
            throw new ApiException(409, "LOAN_LIMIT_REACHED");
        }
        Instant now = clock.instant();
        LoanRow row = new LoanRow();
        row.loanId = UUID.randomUUID().toString();
        row.copy = copy;
        row.memberId = m.id;
        row.outAt = now;
        row.dueAt = now.plus(Duration.ofDays(LOAN_DAYS));
        // The member's reservation of this title is served: its ticket now belongs to the loan.
        Hold served = holds.values().stream()
                .filter(h -> h.memberId.equals(m.id) && h.copy.titleId.equals(copy.titleId)).findFirst().orElse(null);
        if (served != null) {
            holds.remove(served.ticketId);
            row.ticketId = served.ticketId;
            row.ticketCode = served.ticketCode;
        } else {
            newTicket(row);
        }
        loans.put(row.loanId, row);
        audit.add("LOAN_OUT " + row.loanId + " OK");
        return toLoan(row);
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
        if (row.returnedAt != null || !"ACTIVE".equals(m.status) || row.renewals >= MAX_RENEWALS || now.isAfter(row.dueAt)
                || row.report != null) {
            audit.add("LOAN_RENEW " + id + " DENIED_RENEWAL_NOT_ALLOWED");
            throw new ApiException(409, "RENEWAL_NOT_ALLOWED");
        }
        row.dueAt = row.dueAt.plus(Duration.ofDays(LOAN_DAYS));
        row.renewals++;
        audit.add("LOAN_RENEW " + id + " OK");
        return toLoan(row);
    }

    synchronized ReturnResult returnFor(String tagId, String onlyMemberIdOrNull) {
        String tag = tagId(tagId);
        Copy copy = copiesByTag.get(tag);
        LoanRow open = copy == null ? null : loans.values().stream()
                .filter(l -> l.copy.copyId.equals(copy.copyId) && l.returnedAt == null)
                .filter(l -> onlyMemberIdOrNull == null || onlyMemberIdOrNull.equals(l.memberId))
                .findFirst().orElse(null);
        if (open == null) {
            audit.add("LOAN_RETURN " + tag + " DENIED_NOT_FOUND");
            throw new ApiException(404, "NOT_FOUND");
        }
        Fine accrued = closeLoan(open, clock.instant());
        return new ReturnResult(toLoan(open), accrued);
    }

    /** Closes a loan and its report; the overdue fine counts the days up to {@code lateUntil}. */
    private Fine closeLoan(LoanRow open, Instant lateUntil) {
        open.returnedAt = clock.instant();
        open.report = null;
        long overdueDays = overdueDays(open.dueAt, lateUntil);
        Fine accrued = overdueDays > 0
                ? toFine(addFine(open, Math.toIntExact(overdueDays * FINE_PER_DAY_VND), "OVERDUE")) : null;
        audit.add("LOAN_RETURN " + open.loanId + (accrued != null ? " OK_FINED" : " OK"));
        return accrued;
    }

    private FineRow addFine(LoanRow loan, int amountVnd, String kind) {
        FineRow f = new FineRow();
        f.fineId = UUID.randomUUID().toString();
        f.loanId = loan.loanId;
        f.memberId = loan.memberId;
        f.amountVnd = amountVnd;
        f.kind = kind;
        f.assessedAt = clock.instant();
        fines.put(f.fineId, f);
        return f;
    }

    private Loan toLoan(LoanRow r) {
        Instant now = clock.instant();
        boolean renewable = r.returnedAt == null && r.renewals < MAX_RENEWALS && !now.isAfter(r.dueAt) && r.report == null;
        int late = r.returnedAt == null ? Math.toIntExact(overdueDays(r.dueAt, now)) : 0;
        return new Loan(r.loanId, r.copy.copyId, r.copy.titleId, r.copy.title, r.copy.barcode,
                r.outAt, r.dueAt, r.returnedAt, r.renewals, renewable, late, late * FINE_PER_DAY_VND,
                r.ticketCode);
    }

    /** Like the server: whole days past the due date, a started day counting as one; 0 when not past it. */
    private static long overdueDays(Instant dueAt, Instant at) {
        return at.isAfter(dueAt) ? (Duration.between(dueAt, at).toSeconds() + 86_399) / 86_400 : 0;
    }

    private static Fine toFine(FineRow r) {
        return new Fine(r.fineId, r.loanId, r.amountVnd, r.paidAt, r.kind);
    }

    /** The signed message is {@code cardId ‖ nonce}, or {@code "PIN1" ‖ cardId ‖ nonce} for the PIN-bound command. */
    private static boolean verifyRsaSignature(String cardId, byte[] nonce, byte[] signature,
                                              BigInteger modulus, BigInteger exponent, boolean pinBound) {
        try {
            PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(modulus, exponent));
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initVerify(pub);
            if (pinBound) {
                sig.update("PIN1".getBytes(StandardCharsets.US_ASCII));
            }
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

    /** A logged-in staff member; one that must still change the password gets only {@link #requireLoginAny()}'s calls. */
    private void requireLogin() {
        requireLoginAny();
        if (staffRows.get(session.staffId()).mustChange) {
            throw new ApiException(403, "PASSWORD_CHANGE_REQUIRED");
        }
    }

    /** Logged in, whatever the state of the password: what `/api/staff/me` and the own-password change allow. */
    private void requireLoginAny() {
        if (session == null) {
            throw new ApiException(0, ApiException.NOT_LOGGED_IN);
        }
    }

    /**
     * The dangerous staff routes need a password entry within {@link #STEP_UP_WINDOW}. Asks through the prompt, outside
     * the monitor, and returns when fresh; otherwise fails with {@code 403 STEP_UP_REQUIRED}.
     */
    private void ensureFresh(boolean adminOnly) {
        StepUpPrompt prompt;
        synchronized (this) {
            if (adminOnly) {
                requireAdmin();
            } else {
                requireLogin();
            }
            if (!clock.instant().isAfter(authTime.plus(STEP_UP_WINDOW))) {
                return;
            }
            prompt = stepUp;
        }
        if (prompt == null || !StepUpPrompt.ask(prompt, this::reauth)) {
            throw new ApiException(403, "STEP_UP_REQUIRED");
        }
    }

    @Override
    public synchronized void reauth(String password) {
        requireLogin();
        if (password == null || !password.equals(staffRows.get(session.staffId()).password)) {
            throw new ApiException(401, "INVALID_CREDENTIALS");
        }
        authTime = clock.instant();
    }

    @Override
    public synchronized void changeOwnPassword(String currentPassword, String newPassword) {
        requireLoginAny();
        StaffRow s = staffRows.get(session.staffId());
        if (currentPassword == null || !currentPassword.equals(s.password)) {
            throw new ApiException(401, "INVALID_CREDENTIALS");
        }
        checkStaffPassword(newPassword);
        s.password = newPassword;
        s.mustChange = false;
        authTime = clock.instant();
        audit.add("STAFF_PASSWORD " + s.staffId + " SELF");
    }

    @Override
    public void setStepUpPrompt(StepUpPrompt prompt) {
        this.stepUp = prompt;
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
        if (!TAG_ID.matcher(id).matches()) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        return id;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
