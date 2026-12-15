package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import shelftap.server.member.Staff;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** B5: lockout is per account and address (5 in 15 minutes), plus a ceiling per account across addresses (here 8; the default is 50). */
@TestPropertySource(properties = "shelftap.auth.max-failed-logins-per-account=8")
class LockoutPerAddressTest extends IntegrationTest {
    Res from(String path, Object body, String ip) throws Exception {
        return call(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))
                .with(r -> {
                    r.setRemoteAddr(ip);
                    return r;
                }));
    }

    Res memberLogin(Account a, String password, String ip) throws Exception {
        return from("/api/auth/login", Map.of("email", a.email(), "password", password, "deviceId", UUID.randomUUID().toString()), ip);
    }

    Res staffLoginFrom(Account a, String password, String ip) throws Exception {
        return from("/api/staff/login", Map.of("username", a.email(), "password", password, "deviceId", UUID.randomUUID().toString()), ip);
    }

    @Test
    void oneAddressCannotLockTheRealUserOutFromEverywhereElse() throws Exception {
        Account member = newMember();
        for (int i = 0; i < 5; i++) {
            assertEquals("INVALID_CREDENTIALS", memberLogin(member, "wrong password " + i, "10.1.0.1").code());
        }
        Res locked = memberLogin(member, member.password(), "10.1.0.1");
        assertEquals(423, locked.status());
        assertEquals("ACCOUNT_LOCKED", locked.code());

        assertEquals(200, memberLogin(member, member.password(), "10.1.0.2").status(), "the owner, from their own address, gets in");
        assertEquals("ACCOUNT_LOCKED", memberLogin(member, member.password(), "10.1.0.1").code(), "the attacker's address stays locked");
        clock.advance(Duration.ofMinutes(16));
        assertEquals(200, memberLogin(member, member.password(), "10.1.0.1").status());
    }

    @Test
    void theSameGoesForStaff() throws Exception {
        Account staff = newStaff(Staff.Role.ADMIN);
        for (int i = 0; i < 5; i++) {
            assertEquals("INVALID_CREDENTIALS", staffLoginFrom(staff, "wrong password " + i, "10.2.0.1").code());
        }
        assertEquals("ACCOUNT_LOCKED", staffLoginFrom(staff, staff.password(), "10.2.0.1").code());
        assertEquals(200, staffLoginFrom(staff, staff.password(), "10.2.0.2").status());
    }

    @Test
    void guessesFromManyAddressesStillAddUpToALockForEverybody() throws Exception {
        Account member = newMember();
        for (int i = 0; i < 5; i++) {
            memberLogin(member, "wrong password " + i, "10.3.0.1");
        }
        for (int i = 0; i < 3; i++) {
            memberLogin(member, "wrong password " + i, "10.3.0.2");
        }
        Res everyone = memberLogin(member, member.password(), "10.3.0.3");
        assertEquals(423, everyone.status(), "8 failures in total hit the per-account ceiling");
        assertEquals("ACCOUNT_LOCKED", everyone.code());
        clock.advance(Duration.ofMinutes(16));
        assertEquals(200, memberLogin(member, member.password(), "10.3.0.3").status());
    }

    @Test
    void anUnknownEmailIsCountedLikeAKnownOne() throws Exception {
        String ghost = "ghost-" + randomHex(4) + "@test.example";
        for (int i = 0; i < 5; i++) {
            from("/api/auth/login", Map.of("email", ghost, "password", "x", "deviceId", UUID.randomUUID().toString()), "10.4.0.1");
        }
        assertEquals("ACCOUNT_LOCKED", from("/api/auth/login", Map.of("email", ghost, "password", "x", "deviceId", UUID.randomUUID().toString()), "10.4.0.1").code());
    }
}
