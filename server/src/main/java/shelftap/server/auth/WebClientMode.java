package shelftap.server.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Duration;

/**
 * Cookie mode for the staff web UI (API.md "Web client"): the browser sends `X-ShelfTap-Client: web`, the refresh token lives in
 * an HttpOnly cookie and never in a response body. The header and an exact Origin are the CSRF check; SameSite=Strict is the second layer.
 */
@Component
public class WebClientMode {
    public static final String HEADER = "X-ShelfTap-Client";
    public static final String COOKIE = "st_rt";
    static final String COOKIE_PATH = "/api/auth";

    private final String origin;
    private final Duration maxAge;

    WebClientMode(ShelfTapProperties props) {
        this.origin = props.webOrigin().strip();
        this.maxAge = props.auth().staffRefreshAbsolute();
    }

    public boolean requested(HttpServletRequest request) {
        return "web".equals(request.getHeader(HEADER));
    }

    /** The cookie routes only accept the web UI's own origin. A missing or foreign Origin, or an unset origin, is 403. */
    public void requireOrigin(HttpServletRequest request) {
        String sent = request.getHeader(HttpHeaders.ORIGIN);
        if (origin.isEmpty() || sent == null || !origin.equals(sent)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "origin not allowed");
        }
    }

    public String cookieValue(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (COOKIE.equals(c.getName()) && !c.getValue().isBlank()) {
                    return c.getValue();
                }
            }
        }
        return null;
    }

    public String set(String refreshToken) {
        return base(refreshToken).maxAge(maxAge).build().toString();
    }

    public String clear() {
        return base("").maxAge(Duration.ZERO).build().toString();
    }

    private static ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(true).sameSite("Strict").path(COOKIE_PATH);
    }
}
