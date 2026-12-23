package shelftap.server.security;

import org.springframework.http.HttpMethod;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * The routes that need no token: the one list SecurityConfig permits and the generated OpenAPI document reads, so the API docs
 * cannot say "login required" for a route the security chain leaves open (or the other way round).
 */
public final class PublicRoutes {
    public static final String[] POST = {"/api/auth/login", "/api/auth/refresh", "/api/auth/logout", "/api/staff/login",
            "/api/auth/cccd/challenge", "/api/auth/cccd",
            "/api/cards/*/challenge", "/api/cards/*/auth", "/api/cards/*/blocked", "/api/register/*", "/api/recovery/*",
            "/api/recovery/forgot/complete"};
    public static final String[] GET = {"/api/titles", "/api/titles/*", "/api/catalog", "/api/catalog/lookup", "/api/gate/*", "/actuator/health",
            "/account/recover", "/account/recover.js", "/account/recover.css"};

    private static final PathPatternParser PARSER = PathPatternParser.defaultInstance;

    private PublicRoutes() {
    }

    /** True when `method path` is public. The path may be an OpenAPI template such as `/api/titles/{titleId}` (a `*` matches one segment). */
    public static boolean matches(String method, String path) {
        String[] patterns = HttpMethod.POST.name().equals(method) ? POST : HttpMethod.GET.name().equals(method) ? GET : new String[0];
        for (String pattern : patterns) {
            if (PARSER.parse(pattern).matches(org.springframework.http.server.PathContainer.parsePath(path))) {
                return true;
            }
        }
        return false;
    }
}
