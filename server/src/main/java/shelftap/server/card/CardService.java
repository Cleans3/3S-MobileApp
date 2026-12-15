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
import shelftap.server.auth.TrustedDevices;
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

    /** What the card signed: CARD = cardId ‖ nonce (a tap), CARD_PIN = "PIN1" ‖ cardId ‖ nonce (the PIN was verified first). */
    public enum AuthMode { CARD, CARD_PIN }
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
    private final TrustedDevices trustedDevices;

    CardService(CardRepository cards, CardChallengeRepository challenges, MemberRepository members,
                RefreshTokenRepository refreshTokens, TokenService tokens, CardCrypto crypto, AuditService audit, Clock clock, FeeService fees,
                TrustedDevices trustedDevices) {
        this.trustedDevices = trustedDevices;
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

    /** C7 / C7-PIN. The nonce is spent first and whatever follows, so a replayed or retried nonce never gets a second attempt. */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair authenticate(String cardId, String nonceB64, String signatureB64, UUID deviceId, String deviceName, AuthMode mode) {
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
        boolean pinBound = mode == AuthMode.CARD_PIN;
        if (nonce.length != 32 || !crypto.verify(card, nonce, signature, pinBound)) {
            audit.log(Actor.ANON, deviceId, "CARD_AUTH", cardId, "BAD_SIGNATURE");
            throw new ApiException(ErrorCode.CARD_AUTH_FAILED, "signature does not verify");
        }
        // A plain tap proves only that someone holds the card (the card refuses PIN entry over NFC), so it logs in only on a phone
        // where the member signed in with the password (SEC-119). Checked after the signature: only the card's holder learns this.
        if (!pinBound && !trustedDevices.isTrusted(card.memberId, deviceId)) {
            audit.log(Actor.ANON, deviceId, "CARD_AUTH", cardId, "DENIED_UNTRUSTED_DEVICE");
            throw new ApiException(ErrorCode.DEVICE_NOT_TRUSTED, "sign in with the password on this phone once, then the card tap works here");
        }
        // The fee check locks and loads the member row first. Loading the member unlocked before it would leave a stale
        // balance in the persistence context, which the locking query does not refresh (lost update on the wallet).
        if (pinBound) {
            fees.chargeIfDue(card.memberId); // money moves only for a login that proved the PIN
        }
        Member member = members.findById(card.memberId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "member not found"));
        audit.log(Actor.member(member.id), deviceId, "CARD_AUTH", cardId, pinBound ? "OK_PIN" : "OK");
        return tokens.issue(AuthService.memberSubject(member), deviceId, pinBound ? RefreshToken.Method.CARD_PIN : RefreshToken.Method.CARD,
                cardId, null, null, deviceName);
    }

    /**
     * The kiosk reports a card its applet just blocked (3 wrong PINs). The kiosk has no session to do it with: a plain card login
     * is refused on a device without a password login (SEC-119) and the PIN failed, so there is no PIN login either. The card's
     * plain signature over a fresh nonce proves possession, which is enough for a request that only lowers the card's rights: the
     * card is BLOCKED and its sessions end, until a librarian unblocks it. No token is issued.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void reportBlocked(String cardId, String nonceB64, String signatureB64) {
        checkFormat(cardId);
        byte[] nonce = decode(nonceB64);
        byte[] signature = decode(signatureB64);
        if (challenges.consume(cardId, Base64.getEncoder().encodeToString(nonce), clock.instant()) == 0) {
            audit.log(Actor.ANON, null, "CARD_STATUS", cardId, "BLOCK_REPORT_CHALLENGE_EXPIRED");
            throw new ApiException(ErrorCode.CHALLENGE_EXPIRED, "challenge unknown, used or expired");
        }
        Card card = find(cardId);
        if (card.status != Card.Status.ACTIVE) {
            audit.log(Actor.ANON, null, "CARD_STATUS", cardId, "BLOCK_REPORT_CARD_" + card.status);
            throw new ApiException(ErrorCode.CARD_NOT_ACTIVE, "card is " + card.status.name().toLowerCase());
        }
        if (nonce.length != 32 || !crypto.verify(card, nonce, signature, false)) {
            audit.log(Actor.ANON, null, "CARD_STATUS", cardId, "BLOCK_REPORT_BAD_SIGNATURE");
            throw new ApiException(ErrorCode.CARD_AUTH_FAILED, "signature does not verify");
        }
        applyStatus(cardId, card, Card.Status.BLOCKED);
        audit.log(Actor.ANON, null, "CARD_STATUS", cardId, "BLOCKED_BY_CARD");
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

    /**
     * C4 admin login, server half (card-spec §5.1): returns AES-128-ECB(K_admin, challenge) for the 16-byte challenge the
     * card gave, so K_admin never leaves the server after issue. Only for an ACTIVE or BLOCKED card. Every request for a
     * well-formed card ID and challenge is audited, denials included.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public String adminResponse(UUID staffId, String cardId, String challengeB64) {
        checkFormat(cardId);
        byte[] challenge = decode(challengeB64);
        if (challenge.length != 16) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "challenge must be 16 bytes");
        }
        Card card = cards.findById(cardId).orElse(null);
        if (card == null) {
            audit.log(Actor.staff(staffId), null, "CARD_ADMIN_AUTH", cardId, "NOT_FOUND");
            throw new ApiException(ErrorCode.NOT_FOUND, "card not found");
        }
        if (card.status != Card.Status.ACTIVE && card.status != Card.Status.BLOCKED) {
            audit.log(Actor.staff(staffId), null, "CARD_ADMIN_AUTH", cardId, "CARD_" + card.status);
            throw new ApiException(ErrorCode.CARD_NOT_ACTIVE, "card is " + card.status.name().toLowerCase());
        }
        audit.log(Actor.staff(staffId), null, "CARD_ADMIN_AUTH", cardId, "OK");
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
