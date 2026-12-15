package shelftap.server.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
import shelftap.server.member.StaffRepository;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.Paths;
import shelftap.server.web.Problems;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.UUID;

/**
 * While a staff account must change its password (an admin created or reset it), it may call only GET /api/staff/me,
 * POST /api/staff/me/password and /api/auth/*; everything else answers 403 PASSWORD_CHANGE_REQUIRED. Like the member gate, the
 * flag is read from the database on each call, so the gate lifts the moment the password changes.
 */
public class StaffPasswordGateFilter extends OncePerRequestFilter {
    private final StaffRepository staff;
    private final JsonMapper mapper;

    public StaffPasswordGateFilter(StaffRepository staff, JsonMapper mapper) {
        this.staff = staff;
        this.mapper = mapper;
    }

    static boolean allowed(String method, String path) {
        return ("GET".equals(method) && path.equals("/api/staff/me"))
                || ("POST".equals(method) && path.equals("/api/staff/me/password"))
                || path.startsWith("/api/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt && StaffStepUpFilter.isStaff(jwt)
                && !allowed(request.getMethod(), Paths.of(request))
                && staff.findById(UUID.fromString(jwt.getSubject())).map(s -> s.mustChangePassword).orElse(false)) {
            Problems.write(response, mapper, ErrorCode.PASSWORD_CHANGE_REQUIRED, ErrorCode.PASSWORD_CHANGE_REQUIRED.status,
                    "change your password first", null);
            return;
        }
        chain.doFilter(request, response);
    }
}
