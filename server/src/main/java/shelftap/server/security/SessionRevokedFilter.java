package shelftap.server.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
import shelftap.server.auth.RefreshTokenRepository;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.Problems;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.UUID;

/**
 * An access token is a self-contained JWT, so a revoked session would live on until the token expires. Its `sid` names the
 * session (the refresh token family); one indexed lookup per request refuses the token as soon as the family is revoked.
 */
public class SessionRevokedFilter extends OncePerRequestFilter {
    private final RefreshTokenRepository tokens;
    private final JsonMapper mapper;

    public SessionRevokedFilter(RefreshTokenRepository tokens, JsonMapper mapper) {
        this.tokens = tokens;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt && jwt.getClaimAsString("sid") != null
                && tokens.existsByFamilyIdAndRevokedAtIsNotNull(UUID.fromString(jwt.getClaimAsString("sid")))) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            Problems.write(response, mapper, ErrorCode.TOKEN_INVALID, ErrorCode.TOKEN_INVALID.status, "this session has ended", null);
            return;
        }
        chain.doFilter(request, response);
    }
}
