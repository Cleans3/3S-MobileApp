package shelftap.server.cccd;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.audit.AuditService.Actor;
import shelftap.server.auth.AuthService;
import shelftap.server.auth.RefreshToken;
import shelftap.server.auth.TokenPair;
import shelftap.server.auth.TokenService;
import shelftap.server.auth.TrustedDevices;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.member.MemberService;
import shelftap.server.member.PiiCipher;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

/**
 * CCCD chip login (server/API.md). It proves that someone holds the chip, so it follows the rules of a card tap without PIN:
 * trusted phones only, no money, no personal data. Nothing read from the chip is stored, and the number is only ever written
 * to the audit log masked. Denials commit their audit row (noRollbackFor); no write precedes a denial except the spent nonce.
 */
@Service
public class CccdService {
    static final Duration CHALLENGE_TTL = Duration.ofSeconds(60);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CccdVerifier verifier;
    private final CccdChallengeRepository challenges;
    private final MemberRepository members;
    private final PiiCipher pii;
    private final TrustedDevices trustedDevices;
    private final TokenService tokens;
    private final AuditService audit;
    private final Clock clock;

    CccdService(ShelfTapProperties props, CccdChallengeRepository challenges, MemberRepository members, PiiCipher pii,
                TrustedDevices trustedDevices, TokenService tokens, AuditService audit, Clock clock) {
        this.verifier = new CccdVerifier(CscaCertificates.load(props.cccd().csca()));
        this.challenges = challenges;
        this.members = members;
        this.pii = pii;
        this.trustedDevices = trustedDevices;
        this.tokens = tokens;
        this.audit = audit;
        this.clock = clock;
    }

    /** A fresh single-use nonce for the chip to sign, valid for 60 s: 8 bytes, the size of an ICAO active authentication challenge. */
    @Transactional
    public String challenge() {
        byte[] nonce = new byte[8];
        RANDOM.nextBytes(nonce);
        CccdChallenge challenge = new CccdChallenge();
        challenge.nonce = Base64.getEncoder().encodeToString(nonce);
        challenge.expiresAt = clock.instant().plus(CHALLENGE_TTL);
        challenges.save(challenge);
        audit.log(Actor.ANON, null, "CCCD_CHALLENGE", null, "OK");
        return challenge.nonce;
    }

    /** The nonce is spent first; the chip must then verify before any account is looked at. */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair login(String nonceB64, String sodB64, String dg1B64, String dg15B64, String signatureB64,
                           UUID deviceId, String deviceName) {
        byte[] nonce = decode("nonce", nonceB64, 64);
        byte[] sod = decode("sod", sodB64, 8192);
        byte[] dg1 = decode("dg1", dg1B64, 256);
        byte[] dg15 = decode("dg15", dg15B64, 1024);
        byte[] signature = decode("signature", signatureB64, 512);
        if (challenges.consume(Base64.getEncoder().encodeToString(nonce), clock.instant()) == 0) {
            audit.log(Actor.ANON, deviceId, "CCCD_AUTH", null, "CHALLENGE_EXPIRED");
            throw new ApiException(ErrorCode.CHALLENGE_EXPIRED, "challenge unknown, used or expired");
        }
        String cccd;
        try {
            cccd = verifier.verify(sod, dg1, dg15, nonce, signature, clock.instant());
        } catch (CccdVerifier.Failure e) {
            audit.log(Actor.ANON, deviceId, "CCCD_AUTH", null, e.reason.name());
            throw new ApiException(ErrorCode.CCCD_AUTH_FAILED, "the chip data does not verify");
        }
        String target = cccd == null ? null : MemberService.maskCccd(cccd);
        Member member = cccd == null ? null : members.findByCccdIdx(pii.index(cccd)).filter(m -> m.identityVerified).orElse(null);
        if (member == null) {
            audit.log(Actor.ANON, deviceId, "CCCD_AUTH", target, "NOT_REGISTERED");
            throw new ApiException(ErrorCode.CCCD_NOT_REGISTERED, "no member with a verified identity for this ID card");
        }
        // Like a plain card tap (SEC-119), and checked after the chip proved itself: only the card's holder learns this.
        if (!trustedDevices.isTrusted(member.id, deviceId)) {
            audit.log(Actor.ANON, deviceId, "CCCD_AUTH", target, "DENIED_UNTRUSTED_DEVICE");
            throw new ApiException(ErrorCode.DEVICE_NOT_TRUSTED, "sign in with the password on this phone once, then the ID card works here");
        }
        // A suspended member logs in, as with the password; loans and reservations refuse them.
        audit.log(Actor.member(member.id), deviceId, "CCCD_AUTH", target, member.status == Member.Status.SUSPENDED ? "SUSPENDED" : "OK");
        return tokens.issue(AuthService.memberSubject(member), deviceId, RefreshToken.Method.CCCD, null, null, null, deviceName);
    }

    private static byte[] decode(String field, String base64, int maxBytes) {
        try {
            byte[] bytes = Base64.getDecoder().decode(base64);
            if (bytes.length <= maxBytes) {
                return bytes;
            }
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, field + ": not valid Base64");
        }
        throw new ApiException(ErrorCode.VALIDATION_FAILED, field + ": longer than " + maxBytes + " bytes");
    }
}
