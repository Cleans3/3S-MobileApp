package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** A signed-in caller has a request budget of its own, apart from the per-address one on credentials (API.md). */
@TestPropertySource(properties = "shelftap.rate-limit.user-max-requests=5")
class UserRateLimitTest extends IntegrationTest {
    @Test
    void theSixthRequestInTheWindowIsRefusedWithRetryAfterAndTheBudgetComesBack() throws Exception {
        Session me = login(newMember());
        Session other = login(newMember());
        for (int i = 0; i < 5; i++) {
            assertEquals(200, get("/api/me", me.access()).status(), "request " + (i + 1));
        }
        Res sixth = get("/api/me", me.access());
        assertEquals(429, sixth.status());
        assertEquals("RATE_LIMITED", sixth.code());
        assertNotNull(sixth.header("Retry-After"));
        assertEquals(429, post("/api/loans", Map.of("tagId", "FFFFFFFFFFFFFFFF"), me.access()).status(), "every endpoint shares the budget");

        assertEquals(200, get("/api/me", other.access()).status(), "another caller has its own");
        assertEquals(200, get("/api/titles", null).status(), "the public catalog is not counted against a caller");

        clock.advance(Duration.ofMinutes(1));
        assertEquals(200, get("/api/me", me.access()).status(), "a new window");
    }

    @Test
    void sessionsOfOneAccountShareTheBudget() throws Exception {
        Account account = newMember();
        Session a = login(account);
        Session b = login(account);
        for (int i = 0; i < 3; i++) {
            get("/api/me", a.access());
        }
        for (int i = 0; i < 2; i++) {
            get("/api/me", b.access());
        }
        assertEquals(429, get("/api/me", a.access()).status());
        assertEquals(429, get("/api/me", b.access()).status());
    }
}
