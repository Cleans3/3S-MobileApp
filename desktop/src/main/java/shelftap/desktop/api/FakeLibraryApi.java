package shelftap.desktop.api;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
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
 * ACTIVE or BLOCKED cards, the same error codes. Admin keys are derived like the server's (HMAC-SHA256 over
 * {@code "ShelfTap-admin" ‖ cardId}) from a fixed fake master key, so they are deterministic.
 *
 * <p>Seeded with librarian {@value #LIBRARIAN_USERNAME} / {@value #LIBRARIAN_PASSWORD} and the dev profile's sample
 * members (no cards). Thread-safe.
 */
public final class FakeLibraryApi implements LibraryApi {
    public static final String LIBRARIAN_USERNAME = "librarian";
    /** Fake only; the real dev server takes its librarian password from {@code SHELFTAP_DEV_LIBRARIAN_PASSWORD}. */
    public static final String LIBRARIAN_PASSWORD = "fake-librarian-pass";
    public static final String LIBRARIAN_ID = "00000000-0000-4000-8000-000000000001";

    private static final byte[] FAKE_MASTER = "ShelfTap fake master key, not secret".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern CARD_ID = Pattern.compile("[0-9A-F]{16}");
    private static final Pattern CCCD = Pattern.compile("\\d{12}");
    private static final Pattern PHONE = Pattern.compile("\\+?\\d{8,15}");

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
        Instant createdAt;
    }

    private static final class Card {
        String cardId;
        String memberId;
        String status = CARD_ACTIVE;
        Instant issuedAt;
        BigInteger modulus;
        BigInteger exponent;
    }

    private final Clock clock;
    private final Map<String, Member> members = new LinkedHashMap<>();
    private final Map<String, Card> cards = new LinkedHashMap<>();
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
        seed("Võ Minh Đức", "duc.vo@shelftap.test", LocalDate.of(2005, 1, 25), "048205000105", "0912000105", "STUDENT");
    }

    private void seed(String name, String email, LocalDate dob, String cccd, String phone, String type) {
        Member m = newMember(name, email, dob, cccd, phone, type);
        m.mustChangePassword = false;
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
        String id;
        try {
            id = UUID.fromString(memberId == null ? "" : memberId.strip()).toString();
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Member m = members.get(id);
        if (m == null) {
            throw new ApiException(404, "NOT_FOUND");
        }
        return m;
    }

    private static String cardId(String cardId) {
        String id = cardId == null ? "" : cardId.strip().toUpperCase(Locale.ROOT);
        if (!CARD_ID.matcher(id).matches()) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        return id;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
