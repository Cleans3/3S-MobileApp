package shelftap.server.auth;

/** `TokenPair` of API.md. `refreshToken` is null in the web cookie mode: the token travels in an HttpOnly cookie instead. */
public record TokenPair(String accessToken, long accessExpiresIn, String refreshToken, boolean mustChangePassword) {
    public TokenPair withoutRefreshToken() {
        return new TokenPair(accessToken, accessExpiresIn, null, mustChangePassword);
    }
}
