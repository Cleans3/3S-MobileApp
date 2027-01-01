package shelftap.server.card;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.audit.AuditService.Actor;
import shelftap.server.auth.AuthService;
import shelftap.server.auth.RefreshToken;
import shelftap.server.auth.RefreshTokenRepository;
import shelftap.server.auth.TokenPair;
import shelftap.server.auth.TokenService;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.wallet.FeeService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.math.BigInteger;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** Card login (C7) and card issuing. Denials commit their audit row (noRollbackFor); no write precedes a denial. */
@Service
public class CardService {
    static final Duration CHALLENGE_TTL = Duration.ofSeconds(60);
    private static final Pattern CARD_ID = Pattern.compile("[0-9A-F]{16}");
    private static final BigInteger EXPONENT = BigInteger.valueOf(65537);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CardRepository cards;
    private final CardChallengeRepository challenges;
    private final MemberRepository members;
    private final RefreshTokenRepository refreshTokens;
    private final TokenService tokens;
    private final CardCrypto crypto;
    private final AuditService audit;
    private final Clock clock;
    private final FeeService fees;

    CardService(CardRepository cards, CardChallengeRepository challenges, MemberRepository members,
                RefreshTokenRepository refreshTokens, TokenService tokens, CardCrypto crypto, AuditService audit, Clock clock, FeeService fees) {
        this.fees = fees;
        this.cards = cards;
        this.challenges = challenges;
        this.members = members;
        this.refreshTokens = refreshTokens;
        this.tokens = tokens;
        this.crypto = crypto;
        this.audit = audit;
        this.clock = clock;
    }

    /** A fresh single-use nonce, bound to this card and valid for 60 s. */
    @Transactional(noRollbackFor = ApiException.class)
    public String challenge(String cardId) {
        Card card = find(cardId);
        if (card.status != Card.Status.ACTIVE) {
            audit.log(Actor.ANON, null, "CARD_CHALLENGE", cardId, "CARD_" + card.status);
            throw new ApiException(ErrorCode.CARD_NOT_ACTIVE, "card is " + card.status.name().toLowerCase());
        }
        byte[] nonce = new byte[32];
        RANDOM.nextBytes(nonce);
        CardChallenge challenge = new CardChallenge();
        challenge.cardId = cardId;
        challenge.nonce = Base64.getEncoder().encodeToString(nonce);
        challenge.expiresAt = clock.instant().plus(CHALLENGE_TTL);
        challenges.save(challenge);
        audit.log(Actor.ANON, null, "CARD_CHALLENGE", cardId, "OK");
        return challenge.nonce;
    }

    /** C7. The nonce is spent first and whatever follows, so a replayed or retried nonce never gets a second attempt. */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair authenticate(String cardId, String nonceB64, String signatureB64, UUID deviceId) {
        checkFormat(cardId);
        byte[] nonce = decode(nonceB64);
        byte[] signature = decode(signatureB64);
        if (challenges.consume(cardId, Base64.getEncoder().encodeToString(nonce), clock.instant()) == 0) {
            audit.log(Actor.ANON, deviceId, "CARD_AUTH", cardId, "CHALLENGE_EXPIRED");
            throw new ApiException(ErrorCode.CHALLENGE_EXPIRED, "challenge unknown, used or expired");
        }
        Card card = find(cardId);
        if (card.status != Card.Status.ACTIVE) {
            audit.log(Actor.ANON, deviceId, "CARD_AUTH", cardId, "CARD_" + card.status);
            throw new ApiException(ErrorCode.CARD_NOT_ACTIVE, "card is " + card.status.name().toLowerCase());
        }
        if (nonce.length != 32 || !crypto.verify(card, nonce, signature)) {
            audit.log(Actor.ANON, deviceId, "CARD_AUTH", cardId, "BAD_SIGNATURE");
            throw new ApiException(ErrorCode.CARD_AUTH_FAILED, "signature does not verify");
        }
        // The fee check locks and loads the member row first. Loading the member unlocked before it would leave a stale
        // balance in the persistence context, which the locking query does not refresh (lost update on the wallet).
        fees.chargeIfDue(card.memberId);
        Member member = members.findById(card.memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        audit.log(Actor.member(member.id), deviceId, "CARD_AUTH", cardId, "OK");
        return tokens.issue(AuthService.memberSubject(member), deviceId, RefreshToken.Method.CARD, cardId, null);
    }

    /**
     * Card authentication at a point of use other than login (card-spec v3 §8): a kiosk payment. Spends
     * the nonce from {@code POST /api/cards/{cardId}/challenge} first, requires the card to be ACTIVE, and verifies the
     * card's RSA signature. With {@code bind} the card must have signed {@code cardId ‖ SHA-256(nonce ‖ bind)} instead
     * of {@code cardId ‖ nonce}, which ties the signature to one transaction (for example {@code FINE_PAY|<fineId>}), so
     * a signature captured for one payment cannot authorise another. Returns the card. Denials are audited under
     * {@code action}.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Card verifyAtPoint(String cardId, String nonceB64, String signatureB64, String bind, Actor actor, String action) {
        checkFormat(cardId);
        byte[] nonce = decode(nonceB64);
        byte[] signature = decode(signatureB64);
        if (challenges.consume(cardId, Base64.getEncoder().encodeToString(nonce), clock.instant()) == 0) {
            audit.log(actor, null, action, cardId, "CHALLENGE_EXPIRED");
            throw new ApiException(ErrorCode.CHALLENGE_EXPIRED, "challenge unknown, used or expired");
        }
        Card card = find(cardId);
        if (card.status != Card.Status.ACTIVE) {
            audit.log(actor, null, action, cardId, "CARD_" + card.status);
            throw new ApiException(ErrorCode.CARD_NOT_ACTIVE, "card is " + card.status.name().toLowerCase());
        }
        byte[] signed = bind == null ? nonce : bound(nonce, bind);
        if (nonce.length != 32 || !crypto.verify(card, signed, signature)) {
            audit.log(actor, null, action, cardId, "BAD_SIGNATURE");
            throw new ApiException(ErrorCode.CARD_AUTH_FAILED, "signature does not verify");
        }
        return card;
    }

    /** SHA-256(nonce ‖ UTF-8(bind)): the 32 bytes the card signs in place of the nonce for a bound operation. */
    public static byte[] bound(byte[] nonce, String bind) {
        try {
            java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
            sha.update(nonce);
            return sha.digest(bind.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Kiosk payment step-up (card-spec v3 §8): the card of this card-login session must sign {@code bind} with a fresh
     * nonce. A password session (no card) is not asked. The card comes from the session's refresh family, never from
     * the client, so a signature from another card is refused.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void requireSessionCardSignature(UUID memberId, UUID familyId, boolean passwordLogin, String nonceB64,
                                            String signatureB64, String bind, String action) {
        if (passwordLogin) {
            return;
        }
        String cardId = familyId == null ? null : refreshTokens.findFirstByFamilyIdAndCardIdIsNotNull(familyId)
                .map(t -> t.cardId).orElse(null);
        if (cardId == null) {
            throw new ApiException(ErrorCode.FORBIDDEN, "this session was not opened with a card");
        }
        if (nonceB64 == null || nonceB64.isBlank() || signatureB64 == null || signatureB64.isBlank()) {
            audit.log(Actor.member(memberId), null, action, cardId, "NO_CARD_SIGNATURE");
            throw new ApiException(ErrorCode.CARD_SIGNATURE_REQUIRED, "insert the card and sign this transaction");
        }
        Card card = verifyAtPoint(cardId, nonceB64, signatureB64, bind, Actor.member(memberId), action);
        if (!memberId.equals(card.memberId)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "not your card");
        }
        audit.log(Actor.member(memberId), null, action, cardId, "CARD_SIGNED");
    }

    /** New card for a member. The member's earlier live cards are revoked (one live card per member, card-spec §5.1). */
    @Transactional
    public CardIssue issue(UUID staffId, UUID memberId) {
        Member member = members.findById(memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        for (Card old : cards.findByMemberIdAndStatusIn(member.id, List.of(Card.Status.ACTIVE, Card.Status.BLOCKED))) {
            applyStatus(old.cardId, old, Card.Status.REVOKED);
            audit.log(Actor.staff(staffId), null, "CARD_STATUS", old.cardId, "REVOKED_BY_REISSUE");
        }
        String cardId;
        do {
            byte[] id = new byte[8];
            RANDOM.nextBytes(id);
            cardId = HexFormat.of().withUpperCase().formatHex(id);
        } while (cards.existsById(cardId));
        Card card = new Card();
        card.cardId = cardId;
        card.memberId = member.id;
        card.status = Card.Status.ACTIVE;
        card.issuedAt = clock.instant();
        cards.save(card);
        audit.log(Actor.staff(staffId), null, "CARD_ISSUE", cardId, "OK");
        return new CardIssue(cardId, Base64.getEncoder().encodeToString(crypto.adminKey(cardId)));
    }

    /** Byte 0 of a C4 challenge the card made for a forgotten-PIN reset (card-spec v3 §5.1). */
    public static final byte PURPOSE_PIN_RESET = 0x01;

    /**
     * C4 admin login, server half (card-spec §5.1): returns AES-128-ECB(K_admin, challenge) for the 16-byte challenge the
     * card gave, so K_admin never leaves the server after issue. Only for an ACTIVE or BLOCKED card. A challenge whose
     * byte 0 is {@link #PURPOSE_PIN_RESET} lets the card run RESET PIN, so it is answered only for role ADMIN
     * (card-spec v3: the card writes the purpose into byte 0 itself, so a librarian cannot relabel it). Every request
     * for a well-formed card ID and challenge is audited, denials included.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public String adminResponse(UUID staffId, String role, String cardId, String challengeB64) {
        checkFormat(cardId);
        byte[] challenge = decode(challengeB64);
        if (challenge.length != 16) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "challenge must be 16 bytes");
        }
        boolean pinReset = challenge[0] == PURPOSE_PIN_RESET;
        String action = pinReset ? "CARD_ADMIN_AUTH_PIN_RESET" : "CARD_ADMIN_AUTH";
        if (pinReset && !"ADMIN".equals(role)) {
            audit.log(Actor.staff(staffId), null, action, cardId, "DENIED_ROLE_" + role);
            throw new ApiException(ErrorCode.FORBIDDEN, "only an admin may reset a forgotten PIN");
        }
        Card card = cards.findById(cardId).orElse(null);
        if (card == null) {
            audit.log(Actor.staff(staffId), null, action, cardId, "NOT_FOUND");
            throw new ApiException(ErrorCode.NOT_FOUND, "card not found");
        }
        if (card.status != Card.Status.ACTIVE && card.status != Card.Status.BLOCKED) {
            audit.log(Actor.staff(staffId), null, action, cardId, "CARD_" + card.status);
            throw new ApiException(ErrorCode.CARD_NOT_ACTIVE, "card is " + card.status.name().toLowerCase());
        }
        audit.log(Actor.staff(staffId), null, action, cardId, "OK");
        return Base64.getEncoder().encodeToString(crypto.adminResponse(cardId, challenge));
    }

    /** Write-once. A second, different key would let a staff account forge card logins for any member. */
    @Transactional(noRollbackFor = ApiException.class)
    public void registerKey(UUID staffId, String cardId, String modulusB64, String exponentB64) {
        checkFormat(cardId);
        byte[] modulus = decode(modulusB64);
        byte[] exponent = decode(exponentB64);
        boolean wellFormed = modulus.length == 256 && (modulus[0] & 0x80) != 0 && (modulus[255] & 1) == 1
                && new BigInteger(1, exponent).equals(EXPONENT);
        if (!wellFormed) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "key must be RSA-2048 with exponent 65537");
        }
        Card card = cards.lockById(cardId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "card not found"));
        if (card.status == Card.Status.REVOKED) {
            throw new ApiException(ErrorCode.CARD_NOT_ACTIVE, "card is revoked");
        }
        if (card.publicKeyModulus != null) {
            boolean same = Arrays.equals(card.publicKeyModulus, modulus) && Arrays.equals(card.publicKeyExponent, trimmed(exponent));
            audit.log(Actor.staff(staffId), null, "CARD_KEY", cardId, same ? "UNCHANGED" : "REFUSED_OVERWRITE");
            if (!same) {
                throw new ApiException(ErrorCode.KEY_ALREADY_REGISTERED, "a different key is already registered for this card");
            }
            return;
        }
        card.publicKeyModulus = modulus;
        card.publicKeyExponent = trimmed(exponent);
        cards.save(card);
        audit.log(Actor.staff(staffId), null, "CARD_KEY", cardId, "REGISTERED");
    }

    /** `GET /api/cards/{cardId}`: owner and server status of a card, for the desk lock/unlock screen. */
    public record CardOwner(String cardId, UUID memberId, String fullName, String status, java.time.Instant issuedAt) {
    }

    @Transactional
    public CardOwner owner(UUID staffId, String cardId) {
        checkFormat(cardId);
        Card card = cards.findById(cardId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "card not found"));
        Member member = members.findById(card.memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        audit.log(Actor.staff(staffId), null, "CARD_VIEW", cardId, "OK");
        return new CardOwner(card.cardId, member.id, member.fullName, card.status.name(), card.issuedAt);
    }

    /** REVOKED is final. Leaving ACTIVE ends every session that was opened by tapping this card. */
    @Transactional
    public void setStatus(UUID staffId, String cardId, Card.Status status) {
        checkFormat(cardId);
        Card card = cards.lockById(cardId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "card not found"));
        if (card.status == Card.Status.REVOKED && status != Card.Status.REVOKED) {
            throw new ApiException(ErrorCode.CARD_NOT_ACTIVE, "a revoked card cannot be reinstated");
        }
        applyStatus(cardId, card, status);
        audit.log(Actor.staff(staffId), null, "CARD_STATUS", cardId, status.name());
    }

    /**
     * Member reports a card as blocked (3 wrong PINs at the kiosk). The card comes from the session's refresh family,
     * never from client input. Only an ACTIVE card changes; a password session has no card (403).
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void blockOwnCard(UUID memberId, UUID familyId) {
        String cardId = familyId == null ? null : refreshTokens.findFirstByFamilyIdAndCardIdIsNotNull(familyId)
                .map(t -> t.cardId).orElse(null);
        if (cardId == null) {
            audit.log(Actor.member(memberId), null, "CARD_STATUS", "-", "DENIED_NO_CARD_SESSION");
            throw new ApiException(ErrorCode.FORBIDDEN, "this session was not opened with a card");
        }
        Card card = cards.findById(cardId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "card not found"));
        if (!memberId.equals(card.memberId)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "not your card");
        }
        if (card.status == Card.Status.ACTIVE) {
            applyStatus(cardId, card, Card.Status.BLOCKED);
            audit.log(Actor.member(memberId), null, "CARD_STATUS", cardId, "BLOCKED");
        }
    }

    private void applyStatus(String cardId, Card card, Card.Status status) {
        card.status = status;
        cards.save(card);
        if (status != Card.Status.ACTIVE) {
            refreshTokens.revokeForCard(cardId, clock.instant());
            challenges.deleteForCard(cardId);
        }
    }

    private Card find(String cardId) {
        checkFormat(cardId);
        return cards.findById(cardId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "card not found"));
    }

    private static void checkFormat(String cardId) {
        if (!CARD_ID.matcher(cardId).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "cardId must be 16 uppercase hex characters");
        }
    }

    private static byte[] decode(String base64) {
        try {
            return Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "value is not valid Base64");
        }
    }

    /** Exponent without leading zero bytes, so equal keys compare equal however the client padded them. */
    private static byte[] trimmed(byte[] exponent) {
        byte[] unsigned = new BigInteger(1, exponent).toByteArray();
        return unsigned[0] == 0 && unsigned.length > 1 ? Arrays.copyOfRange(unsigned, 1, unsigned.length) : unsigned;
    }

    public record CardIssue(String cardId, String adminKey) {
    }
}
