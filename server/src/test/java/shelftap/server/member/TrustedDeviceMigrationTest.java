package shelftap.server.member;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * V12 on a database with sessions (the integration tests start from an empty one): only the phones behind a live password session
 * from the last 90 days start out trusted, so members already signed in keep their card tap and nothing else gains it.
 */
class TrustedDeviceMigrationTest {
    @Test
    void onlyLivePasswordSessionsOfTheLastNinetyDaysAreTrusted() throws Exception {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        try (PostgreSQLContainer db = new PostgreSQLContainer("postgres:17-alpine")) {
            db.start();
            String url = db.getJdbcUrl(), user = db.getUsername(), password = db.getPassword();
            Flyway.configure().dataSource(url, user, password).javaMigrations(new V10__encrypt_cccd(new PiiCipher(key))).target("11").load().migrate();
            try (Connection c = DriverManager.getConnection(url, user, password); Statement s = c.createStatement()) {
                s.execute("insert into member (id, full_name, email, date_of_birth, cccd_enc, cccd_idx, phone, member_type, status, password_hash,"
                        + " must_change_password, history_enabled, created_at, fee_paid_until) values ('00000000-0000-0000-0000-00000000000a', 'M',"
                        + " 'm@test.example', date '2000-01-01', '\\x01', '\\x02', '0900000000', 'PUBLIC', 'ACTIVE', 'x', false, true, now(), date '2030-01-01')");
                // device 1: live password session -> trusted; 2: revoked; 3: card tap only; 4: password login 100 days ago; 5: rotated (used) token only
                token(s, 1, "PWD", "null", "now() - interval '2 days'", "now() + interval '80 days'", "null");
                token(s, 2, "PWD", "now()", "now() - interval '2 days'", "now() + interval '80 days'", "null");
                token(s, 3, "CARD", "null", "now() - interval '2 days'", "now() + interval '80 days'", "null");
                token(s, 4, "PWD", "null", "now() - interval '100 days'", "now() + interval '1 day'", "null");
                token(s, 5, "PWD", "null", "now() - interval '2 days'", "now() + interval '80 days'", "now()");
            }

            Flyway.configure().dataSource(url, user, password).javaMigrations(new V10__encrypt_cccd(new PiiCipher(key))).load().migrate();

            try (Connection c = DriverManager.getConnection(url, user, password); Statement s = c.createStatement();
                 ResultSet rows = s.executeQuery("select device_id from trusted_device order by device_id")) {
                List<String> trusted = new ArrayList<>();
                while (rows.next()) {
                    trusted.add(rows.getString(1));
                }
                assertEquals(List.of(device(1)), trusted);
            }
        }
    }

    private static String device(int n) {
        return "00000000-0000-0000-0000-00000000000" + n;
    }

    private static void token(Statement s, int n, String method, String revokedAt, String startedAt, String expiresAt, String usedAt) throws Exception {
        s.execute("insert into refresh_token (id, family_id, subject_type, subject_id, token_hash, device_id, method, issued_at, expires_at,"
                + " used_at, revoked_at, family_started_at) values (gen_random_uuid(), gen_random_uuid(), 'MEMBER',"
                + " '00000000-0000-0000-0000-00000000000a', 'hash" + n + "', '" + device(n) + "', '" + method + "', " + startedAt + ", "
                + expiresAt + ", " + usedAt + ", " + revokedAt + ", " + startedAt + ")");
    }
}
