package shelftap.server.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;
import shelftap.server.config.ShelfTapProperties;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Per-address rate limit on every unauthenticated route, one bucket per route group: member login, staff login, refresh, card
 * challenge/auth (the CCCD login shares that bucket), the gate and the public catalog reads. Separate buckets, so a campus NAT whose students hammer the catalog or
 * a kiosk that polls cannot use up the login budget of everyone behind the same address, and the other way round.
 */
public class RateLimitFilter extends OncePerRequestFilter {
    private record Group(String name, String method, Pattern path, int limit) {
        boolean matches(String m, String p) {
            return method.equals(m) && path.matcher(p).matches();
        }
    }

    private final RateLimiter limiter;
    private final JsonMapper mapper;
    private final List<Group> groups;

    public RateLimitFilter(RateLimiter limiter, JsonMapper mapper, ShelfTapProperties.RateLimit limits) {
        this.limiter = limiter;
        this.mapper = mapper;
        int credentials = limits.maxRequests();
        this.groups = List.of(
                new Group("login", "POST", Pattern.compile("/api/auth/login"), credentials),
                new Group("staff-login", "POST", Pattern.compile("/api/staff/login"), credentials),
                new Group("refresh", "POST", Pattern.compile("/api/auth/refresh"), credentials),
                new Group("register", "POST", Pattern.compile("/api/register/[^/]+"), credentials),
                new Group("recovery", "POST", Pattern.compile("/api/recovery/.+"), credentials),
                new Group("card", "POST", Pattern.compile("/api/cards/[^/]+/(challenge|auth|blocked)|/api/auth/cccd(/challenge)?"), credentials),
                new Group("gate", "GET", Pattern.compile("/api/gate/[^/]+"), limits.gateMaxRequests()),
                new Group("public", "GET", Pattern.compile("/api/titles(/[^/]+)?|/api/catalog(/lookup)?"), limits.publicMaxRequests()));
    }

    private Group groupOf(HttpServletRequest request) {
        // The path is decoded, so /api/auth/lo%67in cannot slip past the match.
        String path = Paths.of(request);
        return groups.stream().filter(g -> g.matches(request.getMethod(), path)).findFirst().orElse(null);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return groupOf(request) == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Group group = groupOf(request);
        int retryAfter = limiter.hit(group.name() + ":" + request.getRemoteAddr(), group.limit());
        if (retryAfter > 0) {
            Problems.write(response, mapper, ErrorCode.RATE_LIMITED, ErrorCode.RATE_LIMITED.status,
                    "too many requests", retryAfter);
            return;
        }
        chain.doFilter(request, response);
    }
}
