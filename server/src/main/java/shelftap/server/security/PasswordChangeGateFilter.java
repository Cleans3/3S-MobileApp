package shelftap.server.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
import shelftap.server.member.MemberRepository;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.Paths;
import shelftap.server.web.Problems;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * While a member must change their password, every member endpoint except GET /api/me, POST /api/me/password/code and POST /api/me/password answers 403
 * for password-login tokens (amr=pwd). For card-login tokens (amr=card, or amr=cccd: a chip ID card, held to the same rules), kiosk circulation routes are exempt because the app
 * password is separate from the card PIN; POST /api/me/returns is exempt only when amr also contains pin (CARD_PIN). /api/me/history and /api/me/privacy also
 * pass through so MeController answers STEP_UP_REQUIRED.
 * The flag is read from the database on each call, not from the token, so the gate lifts the moment the password changes.
 */
public class PasswordChangeGateFilter extends OncePerRequestFilter {
    private static final Pattern MEMBER_PATHS = Pattern.compile("/api/(me|loans|reservations)(/.*)?");
    private static final Pattern TOPUP_PATH = Pattern.compile("/api/me/topups/[^/]+");
    private static final Pattern PAY_BALANCE_PATH = Pattern.compile("/api/me/fines/[^/]+/pay-from-balance");
    private static final Pattern RENEW_PATH = Pattern.compile("/api/loans/[^/]+/renew");
    private static final Pattern REPORT_PATH = Pattern.compile("/api/me/loans/[^/]+/report");

    private final MemberRepository members;
    private final JsonMapper mapper;

    public PasswordChangeGateFilter(MemberRepository members, JsonMapper mapper) {
        this.members = members;
        this.mapper = mapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = Paths.of(request);
        boolean allowed = ("GET".equals(request.getMethod()) && path.equals("/api/me"))
                || ("POST".equals(request.getMethod()) && (path.equals("/api/me/password") || path.equals("/api/me/password/code")));
        return allowed || !MEMBER_PATHS.matcher(path).matches();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt && "MEMBER".equals(jwt.getClaimAsString("role"))) {
            if (isCardToken(jwt) && isCardExempt(request.getMethod(), Paths.of(request), hasPinClaim(jwt))) {
                chain.doFilter(request, response);
                return;
            }
            if (members.findById(UUID.fromString(jwt.getSubject())).map(m -> m.mustChangePassword).orElse(false)) {
                Problems.write(response, mapper, ErrorCode.PASSWORD_CHANGE_REQUIRED, ErrorCode.PASSWORD_CHANGE_REQUIRED.status,
                        "change your password first", null);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    static boolean isCardToken(Jwt jwt) {
        List<String> amr = jwt.getClaimAsStringList("amr");
        return amr != null && (amr.contains("card") || amr.contains("cccd")) && !amr.contains("pwd");
    }

    static boolean hasPinClaim(Jwt jwt) {
        List<String> amr = jwt.getClaimAsStringList("amr");
        return amr != null && amr.contains("pin");
    }

    static boolean isCardExempt(String method, String path, boolean hasPin) {
        if ("GET".equals(method)) {
            return path.equals("/api/me") || path.equals("/api/me/loans")
                    || path.equals("/api/me/fines") || path.equals("/api/me/history")
                      || path.equals("/api/me/wallet") || path.equals("/api/me/bills") || TOPUP_PATH.matcher(path).matches();
        }
        if ("POST".equals(method)) {
            if (path.equals("/api/me/returns")) {
                return hasPin;
            }
            return path.equals("/api/loans")
                      || path.equals("/api/me/topups") || path.equals("/api/me/bills/pay") || path.equals("/api/me/card/blocked")
                      || PAY_BALANCE_PATH.matcher(path).matches()
                    || RENEW_PATH.matcher(path).matches() || REPORT_PATH.matcher(path).matches();
        }
        if ("DELETE".equals(method)) {
            return REPORT_PATH.matcher(path).matches();
        }
        if ("PUT".equals(method)) {
            return path.equals("/api/me/privacy");
        }
        return false;
    }
}
