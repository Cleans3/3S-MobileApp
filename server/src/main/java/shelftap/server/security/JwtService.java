package shelftap.server.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import javax.crypto.spec.SecretKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Access tokens: HS256 JWT, 15 minutes. The decoder accepts HS256 only, so `alg: none` and key-confusion
 * tokens are rejected. Claims: sub, role, amr (pwd|card[,pin]|cccd), sid (refresh family), did (device).
 */
@Service
public class JwtService {
    static final String ACCESS_TOKEN_TYPE = "at+jwt";

    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private final Clock clock;
    private final ShelfTapProperties props;

    JwtService(ShelfTapProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
        SecretKeySpec key = new SecretKeySpec(props.jwt().keyBytes(), "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        // typ is checked (RFC 8725 3.11, RFC 9068): only a token minted as an access token is one
        NimbusJwtDecoder nimbus = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256)
                .jwtProcessorCustomizer(p -> p.setJWSTypeVerifier(new DefaultJOSEObjectTypeVerifier<>(new JOSEObjectType(ACCESS_TOKEN_TYPE))))
                .build();
        String audience = props.jwt().audience();
        JwtClaimValidator<java.util.List<String>> audiences = new JwtClaimValidator<>(JwtClaimNames.AUD, aud -> aud != null && aud.contains(audience));
        JwtTimestampValidator timestamps = new JwtTimestampValidator(java.time.Duration.ZERO);
        timestamps.setClock(clock);
        nimbus.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, new JwtIssuerValidator(props.jwt().issuer()), audiences));
        this.decoder = nimbus;
    }

    public JwtDecoder decoder() {
        return decoder;
    }

    /** `authTime` is when the member proved who they are (the login that started the session); a refresh keeps it. */
    public String issue(UUID subject, String role, List<String> amr, UUID familyId, UUID deviceId, Instant authTime) {
        Instant now = clock.instant();
        JwtClaimsSet.Builder builder = JwtClaimsSet.builder()
                .issuer(props.jwt().issuer())
                .audience(List.of(props.jwt().audience()))
                .subject(subject.toString())
                .issuedAt(now)
                .expiresAt(now.plus(props.jwt().accessTtl()))
                .id(UUID.randomUUID().toString())
                .claim("role", role)
                .claim("amr", amr)
                .claim("sid", familyId.toString())
                .claim("auth_time", authTime.getEpochSecond());
        if (deviceId != null) {
            builder.claim("did", deviceId.toString());
        }
        JwtClaimsSet claims = builder.build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).type(ACCESS_TOKEN_TYPE).build(), claims)).getTokenValue();
    }

    /** Who is calling, read from a verified token. */
    public record Caller(UUID id, String role, UUID familyId, boolean passwordLogin, Instant authTime, boolean pinLogin) {
        public static Caller from(Jwt jwt) {
            List<String> amr = jwt.getClaimAsStringList("amr");
            return new Caller(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("role"),
                    UUID.fromString(jwt.getClaimAsString("sid")), amr != null && amr.contains("pwd"), jwt.getClaimAsInstant("auth_time"),
                    amr != null && amr.contains("pin"));
        }

        /**
         * Money routes (top-up, paying a fine from the wallet): a password login, or a card login whose signature proved the PIN
         * (amr "pin"). A tap alone (an NFC phone, a skimmed card) never spends.
         */
        public Caller requireMoneyAuth() {
            if (!passwordLogin && !pinLogin) {
                throw new ApiException(ErrorCode.STEP_UP_REQUIRED, "enter the card PIN or sign in with your password for this action");
            }
            return this;
        }

        /**
         * Password login, and a recent one: for what history, privacy and ending sessions expose. A token without `auth_time`
         * (issued before the claim existed) counts as old.
         */
        public Caller requireFreshPasswordLogin(Instant now, java.time.Duration maxAge) {
            requirePasswordLogin();
            if (!hasFreshPasswordLogin(now, maxAge)) {
                throw new ApiException(ErrorCode.STEP_UP_REQUIRED, "enter your password again for this action");
            }
            return this;
        }

        /** True when {@link #requireFreshPasswordLogin} would pass. */
        public boolean hasFreshPasswordLogin(Instant now, java.time.Duration maxAge) {
            return passwordLogin && authTime != null && !now.isAfter(authTime.plus(maxAge));
        }

        /** A card tap proves possession only. Endpoints on personal data call this and fail closed unless the session came from a password. */
        public Caller requirePasswordLogin() {
            if (!passwordLogin) {
                throw new ApiException(ErrorCode.STEP_UP_REQUIRED, "sign in with your password for this action");
            }
            return this;
        }
    }
}
