package shelftap.server.auth;

/**
 * `TokenPair` of API.md. `refreshToken` is null in the web cookie mode: the token travels in an HttpOnly cookie instead.
 * `cccdCan` is set by the member password login only.
 */
public record TokenPair(String accessToken, long accessExpiresIn, String refreshToken, boolean mustChangePassword, String cccdCan) {
    public TokenPair withoutRefreshToken() {
        return new TokenPair(accessToken, accessExpiresIn, null, mustChangePassword, cccdCan);
    }

    TokenPair withCccdCan(String can) {
        return new TokenPair(accessToken, accessExpiresIn, refreshToken, mustChangePassword, can);
    }
}
