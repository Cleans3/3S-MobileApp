package shelftap.server;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.member.Staff;
import shelftap.server.member.StaffRepository;
import shelftap.server.security.Passwords;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;


/**
 * Full application against a real PostgreSQL (Testcontainers, one container for the whole test JVM) driven through MockMvc.
 * Keys are random per run, so no secret is committed.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(IntegrationTest.ClockConfig.class)
abstract class IntegrationTest {
    static final SecureRandom RANDOM = new SecureRandom();
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");
    static final String JWT_KEY = randomKey();
    static final String MASTER_KEY = randomKey();
    static final String GATE_KEY = randomKey();
    static final String PII_KEY = randomKey();
    static final String APP_DB_USER = "shelftap_app";
    static final String APP_DB_PASSWORD = randomKey();
    static final String PASSWORD = "correct horse battery";

    static {
        POSTGRES.start();
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }

        @Bean
        @Primary
        CapturingMailer testMailer() {
            return new CapturingMailer();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        // Like the deployment: Flyway migrates as the owner, the server runs as a role that can change rows only (AppDbRole).
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.datasource.username", () -> APP_DB_USER);
        registry.add("spring.datasource.password", () -> APP_DB_PASSWORD);
        registry.add("shelftap.jwt.key", () -> JWT_KEY);
        registry.add("shelftap.master.key", () -> MASTER_KEY);
        registry.add("shelftap.gate.key", () -> GATE_KEY);
        registry.add("shelftap.pii.key", () -> PII_KEY);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper json;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    Passwords passwords;
    @Autowired
    MemberRepository members;
    @Autowired
    StaffRepository staffRepository;
    @Autowired
    MutableClock clock;
    @Autowired
    CapturingMailer mailer;

    /**
     * Marks a phone as one where the card's member signed in with the password, which a plain card tap needs (SEC-119). Tests of
     * other card behaviour call it so they need not log in first; TrustedDeviceTest covers the rule itself.
     */
    void trustDevice(String cardId, UUID device) {
        jdbc.sql("insert into trusted_device (member_id, device_id, trusted_at) select member_id, :d, :at from card where card_id = :c"
                + " on conflict (member_id, device_id) do update set trusted_at = excluded.trusted_at")
                .param("d", device).param("c", cardId)
                .param("at", java.time.OffsetDateTime.ofInstant(clock.instant(), java.time.ZoneOffset.UTC)).update(); // the test clock, not the database's
    }

    /** Asks for the password change code and returns it from the captured mail; a throttled or refused request returns the last code. */
    String passwordCode(Session session, String email) throws Exception {
        post("/api/me/password/code", null, session.access());
        String code = mailer.lastCode(email);
        return code == null ? "000000" : code;
    }

    /** The member's password change as the app does it: code first, then the form. */
    Res changePassword(Session session, Account account, String current, String next) throws Exception {
        return post("/api/me/password", Map.of("currentPassword", current, "newPassword", next, "code", passwordCode(session, account.email())),
                session.access());
    }

    static String staffMail() {
        return "staff-" + randomHex(4).toLowerCase() + "@test.example";
    }

    static String randomKey() {
        byte[] key = new byte[32];
        RANDOM.nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return HexFormat.of().withUpperCase().formatHex(b);
    }

    // --- http ---

    record Res(int status, JsonNode body, MockHttpServletResponse raw) {
        String code() {
            return body.path("code").asText();
        }

        String header(String name) {
            return raw.getHeader(name);
        }
    }

    Res call(MockHttpServletRequestBuilder request) throws Exception {
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        String content = response.getContentAsString(StandardCharsets.UTF_8);
        return new Res(response.getStatus(), content.isBlank() ? json.createObjectNode() : json.readTree(content), response);
    }

    static MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String token) {
        return token == null ? request : request.header("Authorization", "Bearer " + token);
    }

    Res get(String path, String token) throws Exception {
        return call(withToken(MockMvcRequestBuilders.get(path), token));
    }

    Res post(String path, Object body, String token) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request.content(json.writeValueAsString(body));
        }
        return call(withToken(request, token));
    }

    Res put(String path, Object body, String token) throws Exception {
        return call(withToken(MockMvcRequestBuilders.put(path).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)), token));
    }

    Res delete(String path, String token) throws Exception {
        return call(withToken(MockMvcRequestBuilders.delete(path), token));
    }

    // --- fixtures ---

    record Account(UUID id, String email, String password) {
    }

    record Session(String access, String refresh, UUID device, JsonNode pair) {
    }

    Account newMember() {
        return newMember(false, Member.Status.ACTIVE);
    }

    Account newMember(boolean mustChangePassword, Member.Status status) {
        Member m = new Member();
        m.fullName = "Test Member";
        m.email = "m-" + randomHex(6).toLowerCase() + "@test.example";
        m.dateOfBirth = LocalDate.of(2000, 1, 1);
        m.cccd = String.valueOf(100_000_000_000L + Math.abs(RANDOM.nextLong() % 899_999_999_999L));
        m.phone = "0900000000";
        m.status = status;
        m.passwordHash = passwords.hash(PASSWORD);
        m.mustChangePassword = mustChangePassword;
        m.historyEnabled = true;
        m.createdAt = clock.instant();
        m.feePaidUntil = java.time.LocalDate.now(clock).plusYears(1);
        members.save(m);
        return new Account(m.id, m.email, PASSWORD);
    }

    Account newStaff(Staff.Role role) {
        Staff s = new Staff();
        s.username = "staff-" + randomHex(6).toLowerCase();
        s.passwordHash = passwords.hash(PASSWORD);
        s.role = role;
        s.active = true;
        s.createdAt = clock.instant();
        staffRepository.save(s);
        return new Account(s.id, s.username, PASSWORD);
    }

    Session login(Account member) throws Exception {
        UUID device = UUID.randomUUID();
        Res res = post("/api/auth/login", java.util.Map.of("email", member.email(), "password", member.password(),
                "deviceId", device.toString()), null);
        if (res.status() != 200) {
            throw new AssertionError("login failed: " + res.status() + " " + res.body());
        }
        return new Session(res.body().get("accessToken").asString(), res.body().get("refreshToken").asString(), device, res.body());
    }

    Session staffLogin(Account staff) throws Exception {
        UUID device = UUID.randomUUID();
        Res res = post("/api/staff/login", java.util.Map.of("username", staff.email(), "password", staff.password(),
                "deviceId", device.toString()), null);
        if (res.status() != 200) {
            throw new AssertionError("staff login failed: " + res.status() + " " + res.body());
        }
        return new Session(res.body().get("accessToken").asString(), res.body().get("refreshToken").asString(), device, res.body());
    }

    Session cardPinSession(Account member, Session librarian) throws Exception {
        Res issued = post("/api/cards", Map.of("memberId", member.id().toString()), librarian.access());
        if (issued.status() != 201) {
            throw new AssertionError("issue card failed: " + issued.status() + " " + issued.body());
        }
        String cardId = issued.body().get("cardId").asString();
        byte[] adminKey = Base64.getDecoder().decode(issued.body().get("adminKey").asString());
        JCardSimCard applet = new JCardSimCard(cardId, adminKey);
        byte[][] key = applet.publicKey();
        Res keyRes = put("/api/cards/" + cardId + "/public-key",
                Map.of("modulus", Base64.getEncoder().encodeToString(key[0]),
                        "exponent", Base64.getEncoder().encodeToString(key[1])), librarian.access());
        if (keyRes.status() != 204) {
            throw new AssertionError("register card key failed: " + keyRes.status() + " " + keyRes.body());
        }
        String nonce = post("/api/cards/" + cardId + "/challenge", null, null).body().get("nonce").asString();
        byte[] sig = applet.signPin(Base64.getDecoder().decode(nonce));
        UUID kiosk = UUID.randomUUID();
        Res auth = post("/api/cards/" + cardId + "/auth", Map.of(
                "nonce", nonce, "signature", Base64.getEncoder().encodeToString(sig),
                "deviceId", kiosk.toString(), "mode", "CARD_PIN"), null);
        if (auth.status() != 200) {
            throw new AssertionError("card PIN auth failed: " + auth.status() + " " + auth.body());
        }
        return new Session(auth.body().get("accessToken").asString(), auth.body().get("refreshToken").asString(), kiosk, auth.body());
    }

    record TitleFixture(UUID titleId, String title, List<String> tagIds, List<UUID> copyIds) {
    }

    TitleFixture newTitle(int copies) {
        return newTitle("Title " + randomHex(4), copies);
    }

    TitleFixture newTitle(String name, int copies) {
        UUID titleId = UUID.randomUUID();
        String isbn = "978" + String.format("%010d", Math.abs(RANDOM.nextLong() % 10_000_000_000L));
        jdbc.sql("insert into title (id, isbn, title, authors, subjects, cover_url) "
                        + "values (:id, :isbn, :title, array['An Author'], array['A Subject'], null)")
                .param("id", titleId).param("isbn", isbn).param("title", name).update();
        List<String> tags = new ArrayList<>();
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < copies; i++) {
            UUID copyId = UUID.randomUUID();
            String tag = randomHex(8);
            jdbc.sql("insert into copy (id, title_id, barcode, tag_id, shelf, status) values (:id, :title, :barcode, :tag, 'T1', 'LENDABLE')")
                    .param("id", copyId).param("title", titleId).param("barcode", "BC-" + randomHex(6)).param("tag", tag).update();
            tags.add(tag);
            ids.add(copyId);
        }
        return new TitleFixture(titleId, name, tags, ids);
    }

    static JsonNode claims(JsonMapper json, String jwt) {
        return json.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    JsonNode claims(String jwt) {
        return claims(json, jwt);
    }
}
