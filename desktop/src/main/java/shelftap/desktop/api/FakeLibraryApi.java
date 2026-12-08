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

    private static final int LOAN_DAYS = 14;
    private static final int MAX_LOANS = 5;
    private static final int MAX_RENEWALS = 1;
    private static final int FINE_PER_DAY_VND = 1000;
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
        String copyId;
        String titleId;
        String title;
        String barcode;
        String tagId;
        boolean lendable;
    }

    private static final class LoanRow {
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

    private final Clock clock;
    private final Map<String, Member> members = new LinkedHashMap<>();
    private final Map<String, Card> cards = new LinkedHashMap<>();
    private final Map<String, Copy> copiesByTag = new LinkedHashMap<>();
    private final Map<String, LoanRow> loans = new LinkedHashMap<>();
    private final Map<String, FineRow> fines = new LinkedHashMap<>();
    private final Map<String, TopupRow> topups = new LinkedHashMap<>();
    private final List<PendingChallenge> challenges = new ArrayList<>();
    private final List<String> audit = new ArrayList<>();
    private long nextCard = 1;
    private long nextMember = 1;
    private StaffSession session;

    public FakeLibraryApi() {
        this(Clock.systemUTC());
    }

    public FakeLibraryApi(Clock clock) {
        this.clock = clock;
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
        c.barcode = String.format("SHELF-%04d", n);
        c.tagId = String.format("0000000000%02X04E0", n);
        c.lendable = lendable;
        copiesByTag.put(c.tagId, c);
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

    // ---- Auth ----

    @Override
    public synchronized void login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            throw new ApiException(401, "INVALID_CREDENTIALS"); // same as HttpLibraryApi: never says which field
        }
        if (!LIBRARIAN_USERNAME.equals(username.strip()) || !LIBRARIAN_PASSWORD.equals(password)) {
            throw new ApiException(401, "INVALID_CREDENTIALS");
        }
        session = new StaffSession(LIBRARIAN_USERNAME, LIBRARIAN_ID, "LIBRARIAN");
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
        boolean alreadyOut = loans.values().stream()
                .anyMatch(l -> l.copy.copyId.equals(copy.copyId) && l.returnedAt == null);
        if (!copy.lendable || alreadyOut) {
            audit.add("LOAN_OUT " + tag + " DENIED_COPY_NOT_AVAILABLE");
            throw new ApiException(409, "COPY_NOT_AVAILABLE");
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
        if (row.returnedAt != null || !"ACTIVE".equals(m.status) || row.renewals >= MAX_RENEWALS || now.isAfter(row.dueAt)) {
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
        Instant now = clock.instant();
        open.returnedAt = now;
        Fine accrued = null;
        if (now.isAfter(open.dueAt)) {
            long overdueDays = (Duration.between(open.dueAt, now).toSeconds() + 86_399) / 86_400;
            FineRow f = new FineRow();
            f.fineId = UUID.randomUUID().toString();
            f.loanId = open.loanId;
            f.memberId = open.memberId;
            f.amountVnd = Math.toIntExact(overdueDays * FINE_PER_DAY_VND);
            f.assessedAt = now;
            fines.put(f.fineId, f);
            accrued = toFine(f);
        }
        audit.add("LOAN_RETURN " + open.loanId + (accrued != null ? " OK_FINED" : " OK"));
        return new ReturnResult(toLoan(open), accrued);
    }

    private Loan toLoan(LoanRow r) {
        Instant now = clock.instant();
        boolean renewable = r.returnedAt == null && r.renewals < MAX_RENEWALS && !now.isAfter(r.dueAt);
        return new Loan(r.loanId, r.copy.copyId, r.copy.titleId, r.copy.title, r.copy.barcode,
                r.outAt, r.dueAt, r.returnedAt, r.renewals, renewable);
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
