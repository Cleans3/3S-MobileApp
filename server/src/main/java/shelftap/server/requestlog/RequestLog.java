package shelftap.server.requestlog;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

/**
 * What the rest of the server tells the request log about the request on this thread (API.md "Request log"): who is calling and
 * which error code was answered. Outside a logged request every call does nothing.
 */
public final class RequestLog {
    static final class Context {
        String errorCode;
        String actorType;
        UUID actorId;
        UUID deviceId;
        UUID familyId;
    }

    private static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();

    private RequestLog() {
    }

    static Context begin() {
        Context context = new Context();
        CURRENT.set(context);
        return context;
    }

    static void end() {
        CURRENT.remove();
    }

    public static void errorCode(String code) {
        Context context = CURRENT.get();
        if (context != null) {
            context.errorCode = code;
        }
    }

    /** A verified access token. */
    public static void caller(Jwt jwt) {
        String device = jwt.getClaimAsString("did");
        String session = jwt.getClaimAsString("sid");
        signedIn("MEMBER".equals(jwt.getClaimAsString("role")) ? "MEMBER" : "STAFF", UUID.fromString(jwt.getSubject()),
                device == null ? null : UUID.fromString(device), session == null ? null : UUID.fromString(session));
    }

    /** The account a session was just issued to (login, refresh, registration), or the one a token names. */
    public static void signedIn(String actorType, UUID actorId, UUID deviceId, UUID familyId) {
        Context context = CURRENT.get();
        if (context != null) {
            context.actorType = actorType;
            context.actorId = actorId;
            context.deviceId = deviceId;
            context.familyId = familyId;
        }
    }
}
