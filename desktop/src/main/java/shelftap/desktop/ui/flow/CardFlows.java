package shelftap.desktop.ui.flow;

import shelftap.desktop.api.ApiException;
import shelftap.desktop.api.IssuedCard;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.MemberCard;
import shelftap.desktop.api.MemberDetail;
import shelftap.desktop.api.MemberSession;
import shelftap.desktop.api.MemberSummary;
import shelftap.desktop.card.CardException;
import shelftap.desktop.card.CardService;
import shelftap.desktop.card.CardStatus;
import shelftap.desktop.card.PinResult;
import shelftap.desktop.card.Profile;
import shelftap.desktop.card.ProfileTlv;
import shelftap.desktop.util.PinRules;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The multi-step card + server flows of the desktop, without any UI: issue, unlock/reset PIN, kiosk PIN check and
 * change, and the card-vs-database profile check. Every method blocks (card APDUs and HTTP), so the UI calls them off
 * the JavaFX thread. Errors surface as {@link shelftap.desktop.card.CardException}, {@link ApiException},
 * {@link IllegalArgumentException} (bad input, e.g. a weak PIN) or {@link IllegalStateException} (wrong card state);
 * all carry a Vietnamese message the UI shows as is. PINs and admin keys are never logged or kept.
 */
public final class CardFlows {
    /** Card expiry written into the profile (tag 07): the issue date plus this many years. The database has no column. */
    public static final int CARD_VALID_YEARS = 4;

    private final CardService card;
    private final LibraryApi api;
    private final Clock clock;

    public CardFlows(CardService card, LibraryApi api) {
        this(card, api, Clock.systemDefaultZone());
    }

    public CardFlows(CardService card, LibraryApi api, Clock clock) {
        this.card = Objects.requireNonNull(card);
        this.api = Objects.requireNonNull(api);
        this.clock = Objects.requireNonNull(clock);
    }

    public CardService card() {
        return card;
    }

    public LibraryApi api() {
        return api;
    }

    // ---- Issue ----

    /**
     * What {@link #issue} did. {@code publicKeyRegistered} says whether the card's public key reached the server
     * ({@code PUT /api/cards/{cardId}/public-key}); if not, {@code publicKeyProblem} is the Vietnamese reason. The card
     * is usable either way at checkpoint 1 (the key is only needed for card login, C7).
     */
    public record IssueResult(String cardId, Profile profile, int photoBytes, boolean publicKeyRegistered,
                              String publicKeyProblem) {
    }

    /**
     * Issues the blank card in the reader to {@code memberId} (card-spec §8, mo-ta-bai-toan §9.1): checks the PIN and
     * the card, builds the profile from the database record, then {@code POST /api/cards}, ISSUE, UPDATE PROFILE, the
     * photo, and finally GET PUBLIC KEY + {@code PUT public-key}. The admin key is zeroed as soon as ISSUE is sent.
     *
     * <p>If a step after {@code POST /api/cards} fails, the server already has an ACTIVE card row that the card does
     * not match. The thrown {@link IllegalStateException} says so and how to recover: issuing again (after "Thẻ trắng
     * mới" if ISSUE already went through) creates a new row, and the server revokes the orphan.
     *
     * @param photoJpeg already resized JPEG (see {@link shelftap.desktop.util.PhotoResizer}), or null for no photo
     */
    public IssueResult issue(String memberId, String pin, String pinRepeat, byte[] photoJpeg) {
        String weak = PinRules.problem(pin, pinRepeat);
        if (weak != null) {
            throw new IllegalArgumentException(weak);
        }
        if (photoJpeg != null && photoJpeg.length > shelftap.desktop.util.PhotoResizer.MAX_BYTES) {
            throw new IllegalArgumentException("Ảnh quá lớn cho thẻ: " + photoJpeg.length + " byte.");
        }
        requireBlank(card.status());

        MemberDetail member = api.member(memberId);
        if (!"ACTIVE".equals(member.status())) {
            throw new IllegalStateException("Thành viên đang bị tạm ngưng, không phát hành thẻ được.");
        }
        Profile profile = profileOf(member, today().plusYears(CARD_VALID_YEARS));
        ProfileTlv.encode(profile); // fail on a profile the card cannot hold before the server creates a card row

        IssuedCard issued = api.createCard(memberId);
        String cardId = issued.cardId();
        String step = "ISSUE";
        int photoBytes = 0;
        try {
            byte[] key = issued.adminKey();
            try {
                card.issue(HexFormat.of().parseHex(cardId), pin, key);
            } finally {
                Arrays.fill(key, (byte) 0);
                issued.wipe();
            }
            step = "ghi hồ sơ lên thẻ";
            card.writeProfile(profile);
            if (photoJpeg != null && photoJpeg.length > 0) {
                step = "ghi ảnh lên thẻ";
                card.writePhoto(photoJpeg);
                photoBytes = photoJpeg.length;
            }
        } catch (RuntimeException e) {
            throw halfIssued(cardId, step, e);
        }

        String keyProblem = null;
        try {
            api.registerPublicKey(cardId, card.publicKey());
        } catch (RuntimeException e) {
            keyProblem = "Chưa đăng ký được khóa công khai của thẻ lên máy chủ: " + reason(e);
        }
        return new IssueResult(cardId, profile, photoBytes, keyProblem == null, keyProblem);
    }

    /** The error for a failure after the server created the card row: what happened and how to recover. */
    private IllegalStateException halfIssued(String cardId, String step, RuntimeException cause) {
        boolean stillBlank;
        try {
            stillBlank = card.status().state() == CardStatus.State.BLANK;
        } catch (RuntimeException e) {
            stillBlank = false;
        }
        String recovery = stillBlank
                ? "Thẻ vẫn là thẻ trắng: bấm Phát hành thẻ lại."
                : "Thẻ đã nhận ISSUE nhưng chưa ghi đủ dữ liệu: bấm \"Thẻ trắng mới\" (thẻ thật: cài lại applet) rồi phát hành lại.";
        return new IllegalStateException("Máy chủ đã tạo thẻ " + cardId + " nhưng bước " + step + " thất bại: "
                + reason(cause) + "\n" + recovery + " Lần phát hành sau sẽ thu hồi thẻ " + cardId + " trên máy chủ.", cause);
    }

    /** The Vietnamese message of a flow error; never the text of an unexpected exception. */
    private static String reason(RuntimeException e) {
        if (e instanceof shelftap.desktop.card.CardException || e instanceof ApiException
                || e instanceof IllegalArgumentException || e instanceof IllegalStateException) {
            if (e.getMessage() != null && !e.getMessage().isBlank()) {
                return e.getMessage();
            }
        }
        return "lỗi " + e.getClass().getSimpleName() + ".";
    }

    private static void requireBlank(CardStatus s) {
        if (s.state() != CardStatus.State.BLANK) {
            throw new IllegalStateException("Thẻ trong đầu đọc đã được phát hành (số thẻ " + serverCardId(s)
                    + "). Hãy dùng \"Thẻ trắng mới\" để lấy một thẻ trắng.");
        }
    }

    // ---- Unlock / reset PIN ----

    /**
     * Unlocks or resets the PIN of the card in the reader (mo-ta-bai-toan §9.2): GET CHALLENGE on the card,
     * {@code POST admin-response} (the server answers it, K_admin stays there), ADMIN AUTH, RESET PIN (tries back to 3),
     * then {@code PUT status ACTIVE}. Returns the card ID.
     */
    public String unlock(String newPin, String newPinRepeat) {
        String weak = PinRules.problem(newPin, newPinRepeat);
        if (weak != null) {
            throw new IllegalArgumentException(weak);
        }
        CardStatus s = card.status();
        if (s.state() == CardStatus.State.BLANK) {
            throw new IllegalStateException("Thẻ trong đầu đọc là thẻ trắng, chưa phát hành nên không có PIN để đặt lại.");
        }
        String cardId = serverCardId(s);
        card.adminRespond(api.adminResponse(cardId, card.adminChallenge()));
        card.resetPin(newPin);
        try {
            api.setCardStatus(cardId, LibraryApi.CARD_ACTIVE);
        } catch (RuntimeException e) {
            // The card is already unlocked with the new PIN; only the server row lags behind. Running unlock again
            // fixes it (admin-response is allowed for a BLOCKED card).
            throw new IllegalStateException("Đã đặt PIN mới trên thẻ " + cardId + " nhưng chưa đưa được trạng thái trên "
                    + "máy chủ về Đang dùng: " + reason(e) + "\nBấm \"Mở khóa và đặt PIN mới\" lần nữa để thử lại.", e);
        }
        return cardId;
    }

    // ---- Kiosk ----

    public static final String CARD_INVALID_MESSAGE = "Thẻ không hợp lệ hoặc đã bị thu hồi, gặp thủ thư.";

    /**
     * Kiosk step 1 (SPEC.md §3.3), before the PIN is asked: reads the C8 status and asks the server for a challenge, which it
     * gives only for an ACTIVE card, so a lost or revoked card is refused before any PIN is typed. It opens no session: the
     * server refuses a plain card login from the kiosk (SEC-119), so the first session is the PIN-bound one of
     * {@link #authenticateWithPin}. The unused nonce expires after 60 s.
     */
    public String checkCard(MemberSession memberSession) {
        Objects.requireNonNull(memberSession);
        memberSession.logout();
        CardStatus s = card.status();
        if (s.state() == CardStatus.State.BLANK) {
            throw new IllegalStateException("Thẻ chưa phát hành.");
        }
        if (s.state() == CardStatus.State.BLOCKED) {
            throw new IllegalStateException("Thẻ bị khóa, vui lòng gặp thủ thư.");
        }
        String cardId = serverCardId(s);
        try {
            memberSession.cardChallenge(cardId);
            return cardId;
        } catch (ApiException e) {
            if (isTransientOrTransportError(e.code())) {
                throw e;
            }
            throw new IllegalStateException(CARD_INVALID_MESSAGE, e);
        }
    }

    /**
     * Kiosk step after the right PIN (S2): a fresh server nonce, AUTHENTICATE_PIN on the card (which only signs when this
     * card session verified the PIN) and {@code POST /api/cards/{cardId}/auth} with {@code mode = CARD_PIN}. The member
     * session then holds the token with {@code amr = ["card","pin"]} that the money routes need. This is the first session of
     * a kiosk visit ({@link #checkCard} opens none); on any failure it is logged out. The PIN itself never leaves the card.
     *
     * @throws shelftap.desktop.card.CardException with a clear message when the applet has no AUTHENTICATE_PIN
     */
    public void authenticateWithPin(MemberSession memberSession) {
        Objects.requireNonNull(memberSession);
        String cardId = serverCardId(card.status());
        try {
            byte[] nonce = memberSession.cardChallenge(cardId);
            byte[] signature = card.authenticatePin(nonce);
            memberSession.cardAuth(cardId, nonce, signature, true);
        } catch (RuntimeException e) {
            memberSession.logout();
            throw e;
        }
    }

    private static boolean isTransientOrTransportError(String code) {
        return ApiException.NETWORK_ERROR.equals(code) || ApiException.TLS_ERROR.equals(code)
                || ApiException.TIMEOUT.equals(code) || ApiException.SERVER_ERROR.equals(code)
                || "RATE_LIMITED".equals(code);
    }

    /**
     * A PIN check at the kiosk. {@code serverWarning} is set when the card got blocked but reporting BLOCKED to the
     * server failed (the card is blocked either way).
     */
    public record PinCheck(PinResult result, String serverWarning) {
    }

    /** VERIFY PIN; when the card answers BLOCKED, reports {@code BLOCKED} to the server ({@code PUT status}, librarian session). */
    public PinCheck verifyPin(String pin) {
        return verifyPin(pin, null);
    }

    /**
     * VERIFY PIN at the kiosk: when the card answers BLOCKED, reports it with {@link MemberSession#reportBlocked} (the card signs
     * a fresh server nonce, no session needed), so no librarian has to be logged in. With a null
     * {@code memberSession} it uses the librarian's {@code PUT status} like {@link #verifyPin(String)}.
     */
    public PinCheck verifyPin(String pin, MemberSession memberSession) {
        if (!PinRules.isSixDigits(pin)) {
            throw new IllegalArgumentException(PinRules.NOT_SIX_DIGITS);
        }
        PinResult r = card.verifyPin(pin);
        return new PinCheck(r, r.outcome() == PinResult.Outcome.BLOCKED ? reportBlocked(memberSession) : null);
    }

    /** CHANGE PIN after the weak-PIN check on the new one; a BLOCKED answer is reported like {@link #verifyPin}. */
    public PinCheck changePin(String oldPin, String newPin, String newPinRepeat) {
        return changePin(oldPin, newPin, newPinRepeat, null);
    }

    /** As {@link #changePin(String, String, String)}, reporting a BLOCKED answer through the kiosk's member session. */
    public PinCheck changePin(String oldPin, String newPin, String newPinRepeat, MemberSession memberSession) {
        if (!PinRules.isSixDigits(oldPin)) {
            throw new IllegalArgumentException("PIN cũ phải gồm đúng 6 chữ số.");
        }
        String weak = PinRules.problem(newPin, newPinRepeat);
        if (weak != null) {
            throw new IllegalArgumentException(weak);
        }
        if (newPin.equals(oldPin)) {
            throw new IllegalArgumentException("PIN mới phải khác PIN cũ.");
        }
        PinResult r = card.changePin(oldPin, newPin);
        return new PinCheck(r, r.outcome() == PinResult.Outcome.BLOCKED ? reportBlocked(memberSession) : null);
    }

    /**
     * Tells the server the card is BLOCKED; returns null on success, else the Vietnamese error. With a member session
     * the call is {@code POST /api/cards/{id}/blocked} with the card's own signature, otherwise the librarian's
     * {@code PUT /api/cards/{id}/status}.
     */
    private String reportBlocked(MemberSession memberSession) {
        try {
            if (memberSession != null) {
                String cardId = serverCardId(card.status());
                byte[] nonce = memberSession.cardChallenge(cardId);
                memberSession.reportBlocked(cardId, nonce, card.authenticate(nonce)); // a blocked card still signs a plain nonce
            } else {
                api.setCardStatus(serverCardId(card.status()), LibraryApi.CARD_BLOCKED);
            }
            return null;
        } catch (ApiException e) {
            return "Không báo được trạng thái khóa lên máy chủ: " + e.getMessage();
        } catch (RuntimeException e) {
            return "Không báo được trạng thái khóa lên máy chủ.";
        }
    }

    /** What a successful kiosk session shows: the profile and the photo (empty if none). */
    public record CardContents(Profile profile, byte[] photo) {
    }

    /** READ PROFILE + PHOTO READ (needs a verified PIN). */
    public CardContents readContents() {
        return new CardContents(card.readProfile(), card.readPhoto());
    }

    // ---- Card profile vs database ----

    /** One profile field compared: label, value on the card, value expected from the database. */
    public record FieldDiff(String field, String onCard, String inDatabase) {
        public boolean matches() {
            return Objects.equals(onCard, inDatabase);
        }
    }

    /**
     * Result of {@link #checkProfile}. {@code member} is null when no database record could be matched to the card;
     * then {@code expected} is null and {@code diffs} only lists the card's values.
     */
    public record ProfileCheck(String cardId, Profile onCard, byte[] photo, MemberDetail member, Profile expected,
                               List<FieldDiff> diffs) {
        public boolean allMatch() {
            return member != null && diffs.stream().allMatch(FieldDiff::matches);
        }
    }

    /**
     * Reads the card's profile and photo (needs a verified PIN) and finds the member it belongs to.
     *
     * <p>How the member is found: the card stores only the first 16 characters of {@code member.id}, and the API has
     * no lookup by card ID or by that prefix. The profile holds the full 12-digit CCCD, which
     * {@code GET /api/members?q=} matches exactly, so the flow searches by the card's CCCD and keeps the hit whose
     * {@code memberId} starts with the card's member code. It then checks that the card's ID is one of that member's
     * cards. If the CCCD on the card was changed, nothing matches and the librarian picks the member by hand
     * ({@link #checkProfile(String)} with a member ID).
     */
    public ProfileCheck checkProfile() {
        return checkProfile(null);
    }

    /** As {@link #checkProfile()}, against the given member (picked by the librarian) instead of searching. */
    public ProfileCheck checkProfile(String memberId) {
        CardStatus s = card.status();
        if (s.state() == CardStatus.State.BLANK) {
            throw new IllegalStateException("Thẻ trắng, chưa có hồ sơ.");
        }
        Profile onCard = card.readProfile();
        byte[] photo = card.readPhoto();
        String cardId = serverCardId(s);
        MemberDetail member = memberId != null ? api.member(memberId) : findMember(onCard);
        Profile expected = member == null ? null : profileOf(member, expectedExpiry(onCard, member, cardId));
        return new ProfileCheck(cardId, onCard, photo, member, expected, compare(onCard, expected));
    }

    private MemberDetail findMember(Profile onCard) {
        if (onCard.cccd() == null || onCard.memberCode() == null || !onCard.cccd().matches("\\d{12}")) {
            return null;
        }
        for (MemberSummary m : api.searchMembers(onCard.cccd())) {
            if (Profile.memberCodeOf(m.memberId()).equals(onCard.memberCode())) {
                return api.member(m.memberId());
            }
        }
        return null;
    }

    /** The card keeps its own expiry; if missing, issue date of this card on the server + validity, else today + validity. */
    private LocalDate expectedExpiry(Profile onCard, MemberDetail member, String cardId) {
        if (onCard.cardExpiry() != null) {
            return onCard.cardExpiry();
        }
        for (MemberCard c : member.cards()) {
            if (c.cardId().equalsIgnoreCase(cardId) && c.issuedAt() != null) {
                return LocalDate.ofInstant(c.issuedAt(), clock.getZone()).plusYears(CARD_VALID_YEARS);
            }
        }
        return today().plusYears(CARD_VALID_YEARS);
    }

    /** UPDATE PROFILE with {@code expected} (from {@link ProfileCheck#expected()}); needs PIN or admin. */
    public void rewriteProfile(Profile expected) {
        Objects.requireNonNull(expected, "Chưa có hồ sơ từ cơ sở dữ liệu để ghi.");
        card.writeProfile(expected);
    }

    /** PHOTO BEGIN + WRITE ×n with an already resized JPEG; needs PIN or admin. */
    public void replacePhoto(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) {
            throw new IllegalArgumentException("Chưa chọn ảnh.");
        }
        card.writePhoto(jpeg);
    }

    public static List<FieldDiff> compare(Profile onCard, Profile expected) {
        List<FieldDiff> out = new ArrayList<>();
        out.add(diff("Mã thành viên", onCard, expected, Profile::memberCode));
        out.add(diff("Họ tên", onCard, expected, Profile::fullName));
        out.add(diff("Ngày sinh", onCard, expected, Profile::dateOfBirth));
        out.add(diff("CCCD", onCard, expected, Profile::cccd));
        out.add(diff("Số điện thoại", onCard, expected, Profile::phone));
        out.add(diff("Ưu đãi", onCard, expected, p -> p.memberType() == null ? null : memberTypeLabel(p.memberType().name())));
        out.add(diff("Hạn thẻ", onCard, expected, Profile::cardExpiry));
        return out;
    }

    private static FieldDiff diff(String label, Profile a, Profile b, java.util.function.Function<Profile, Object> f) {
        return new FieldDiff(label, a == null ? null : str(f.apply(a)), b == null ? null : str(f.apply(b)));
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    // ---- Mapping ----

    /** The card profile for a database record (card-spec §6): member code is the first 16 chars of member.id. */
    public static Profile profileOf(MemberDetail m, LocalDate expiry) {
        return new Profile(Profile.memberCodeOf(m.memberId()), m.fullName(), m.dateOfBirth(), m.cccd(), m.phone(),
                memberType(m.memberType()), expiry);
    }

    static Profile.MemberType memberType(String apiType) {
        if (apiType == null) {
            return null;
        }
        try {
            return Profile.MemberType.valueOf(apiType.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Loại thành viên không hợp lệ: " + apiType);
        }
    }

    /** Vietnamese label of an API member type. */
    public static String memberTypeLabel(String apiType) {
        if (apiType == null) {
            return "";
        }
        return switch (apiType) {
            case "STUDENT" -> "Sinh viên";
            case "STAFF" -> "Cán bộ";
            case "PUBLIC" -> "Không ưu đãi";
            default -> apiType;
        };
    }

    /** The member's fee discounts, "—" when there is none. */
    public static String discountsLabel(java.util.List<String> discounts) {
        return discounts == null || discounts.isEmpty() ? "—"
                : discounts.stream().map(CardFlows::memberTypeLabel).collect(java.util.stream.Collectors.joining(", "));
    }

    /** Vietnamese label of an API card status. */
    public static String cardStatusLabel(String status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case LibraryApi.CARD_ACTIVE -> "Đang dùng";
            case LibraryApi.CARD_BLOCKED -> "Bị khóa";
            case LibraryApi.CARD_LOST -> "Báo mất";
            case LibraryApi.CARD_REVOKED -> "Đã thu hồi";
            default -> status;
        };
    }

    /** The card ID as the server writes it: 16 uppercase hex digits. */
    public static String serverCardId(CardStatus s) {
        return s.cardIdHex().toUpperCase(Locale.ROOT);
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
