package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import shelftap.server.member.Staff;
import shelftap.server.security.JwtService;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * B4: with profile dev the simulated bank callback exists, but only for the member who owns the top-up, logged in with the
 * password or a card PIN, and under a daily cap. The shared test database is migrated without the dev catalog (V100).
 */
@ActiveProfiles("dev")
@TestPropertySource(properties = {"spring.flyway.locations=classpath:db/migration", "shelftap.wallet.dev-topup-daily-cap=100000"})
class DevTopupTest extends IntegrationTest {
    @Autowired
    JwtService jwt;

    String topup(Session s, long amount) throws Exception {
        Res created = post("/api/me/topups", Map.of("amountVnd", amount), s.access());
        assertEquals(201, created.status());
        return created.body().get("topupId").asString();
    }

    Res confirm(String topupId, String token) throws Exception {
        return post("/api/dev/topups/" + topupId + "/confirm", null, token);
    }

    long balance(Account a) {
        return jdbc.sql("select balance_vnd from member where id = :id").param("id", a.id()).query(Long.class).single();
    }

    @Test
    void theOwnerConfirmsWithThePasswordAndNobodyElseCan() throws Exception {
        Account member = newMember();
        Session s = login(member);
        String id = topup(s, 50_000);

        assertEquals(401, confirm(id, null).status(), "no token: the route is no longer public");
        assertEquals(0, balance(member));
        Res staff = confirm(id, staffLogin(newStaff(Staff.Role.LIBRARIAN)).access());
        assertEquals(403, staff.status());
        assertEquals("FORBIDDEN", staff.code());
        Res stranger = confirm(id, login(newMember()).access());
        assertEquals(404, stranger.status(), "somebody else's top-up looks like an unknown one");
        assertEquals(0, balance(member));

        Res paid = confirm(id, s.access());
        assertEquals(200, paid.status());
        assertEquals("PAID", paid.body().get("status").asString());
        assertEquals(50_000, balance(member));
        assertEquals(200, confirm(id, s.access()).status(), "idempotent");
        assertEquals(50_000, balance(member));
    }

    @Test
    void aTapWithoutPinCannotConfirmButACardPinSessionCan() throws Exception {
        Account member = newMember();
        Session password = login(member);
        String id = topup(password, 20_000);
        UUID sid = UUID.fromString(claims(password.access()).get("sid").asString());
        String tap = jwt.issue(member.id(), "MEMBER", List.of("card"), sid, password.device(), clock.instant());
        String pin = jwt.issue(member.id(), "MEMBER", List.of("card", "pin"), sid, password.device(), clock.instant());

        Res refused = confirm(id, tap);
        assertEquals(403, refused.status());
        assertEquals("STEP_UP_REQUIRED", refused.code());
        assertEquals(0, balance(member));
        assertEquals(200, confirm(id, pin).status());
        assertEquals(20_000, balance(member));
    }

    @Test
    void aMemberCannotCreditMoreThanTheDailyCap() throws Exception {
        Account member = newMember();
        Session s = login(member);
        String first = topup(s, 60_000);
        String second = topup(s, 60_000);
        assertEquals(200, confirm(first, s.access()).status());

        Res over = confirm(second, s.access());
        assertEquals(409, over.status());
        assertEquals("CONFLICT", over.code());
        assertEquals(60_000, balance(member));
        assertEquals("PENDING", get("/api/me/topups/" + second, s.access()).body().get("status").asString(), "refused, not expired");

        String small = topup(s, 40_000);
        assertEquals(200, confirm(small, s.access()).status(), "exactly the cap is fine");
        assertEquals(100_000, balance(member));

        clock.advance(Duration.ofHours(25)); // next library day
        s = login(member);
        assertEquals(200, confirm(topup(s, 60_000), s.access()).status());
        assertEquals(160_000, balance(member));
        assertEquals(1, jdbc.sql("select count(*) from audit_log where action = 'WALLET_QR_TOPUP' and outcome = 'DENIED_DAILY_CAP' and target = :t")
                .param("t", second).query(Long.class).single());
    }
}
