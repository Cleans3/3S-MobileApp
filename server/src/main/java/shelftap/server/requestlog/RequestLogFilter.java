package shelftap.server.requestlog;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;
import shelftap.server.web.Paths;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One row per /api request (API.md "Request log"). It runs outside the security chain, so refusals there (401, 403, 429) are
 * logged too. Only the route template is stored, never the path, the query or a body.
 */
@Component
@Order(-200) // before Spring Security's chain (-100)
class RequestLogFilter extends OncePerRequestFilter {
    static final String UNMATCHED = "(unmatched)";
    private static final Pattern UUID_TEXT = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private final RequestLogStore store;
    private final RequestMappingHandlerMapping mappings;
    private final Clock clock;

    RequestLogFilter(RequestLogStore store, @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings, Clock clock) {
        this.store = store;
        this.mappings = mappings;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = Paths.of(request);
        return !path.startsWith("/api/") || ("GET".equals(request.getMethod()) && path.equals("/api/admin/request-log"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Instant at = clock.instant();
        long start = System.nanoTime();
        RequestLog.Context context = RequestLog.begin();
        int status = 500; // stays when the chain throws
        try {
            chain.doFilter(request, response);
            status = response.getStatus();
        } finally {
            RequestLog.end();
            UUID device = context.deviceId != null ? context.deviceId : claimedDevice(request);
            store.add(new RequestLogStore.Entry(at, request.getMethod(), route(request), status, context.errorCode,
                    (int) ((System.nanoTime() - start) / 1_000_000), context.actorType, context.actorId,
                    device == null ? null : device.toString(), context.familyId, request.getRemoteAddr()));
        }
    }

    private String route(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern == null) { // refused before dispatch: ask the handler mapping which route it was
            try {
                if (!ServletRequestPathUtils.hasParsedRequestPath(request)) {
                    ServletRequestPathUtils.parseAndCache(request);
                }
                mappings.getHandler(request);
                pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            } catch (Exception noRoute) { // wrong method or media type: no template, and the path itself is never stored
                return UNMATCHED;
            }
        }
        return pattern == null || "/**".equals(pattern.toString()) ? UNMATCHED : pattern.toString();
    }

    /** X-Device-Id is a client claim: only a UUID is stored, so nobody writes free text into the log. */
    private static UUID claimedDevice(HttpServletRequest request) {
        String header = request.getHeader("X-Device-Id");
        return header != null && UUID_TEXT.matcher(header).matches() ? UUID.fromString(header) : null;
    }
}
