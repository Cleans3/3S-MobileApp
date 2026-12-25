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

/** V20 and later on a database that already holds members and circulation rows (the integration tests start from an empty one). */
class RedesignMigrationTest {
    private static final String MEMBER = "'00000000-0000-0000-0000-0000000000%02d'";

    @Test
    void aDatabaseFilledAtV19KeepsEveryMembersFee() throws Exception {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        try (PostgreSQLContainer db = new PostgreSQLContainer("postgres:17-alpine")) {
            db.start();
            String url = db.getJdbcUrl(), user = db.getUsername(), password = db.getPassword();
            Flyway.configure().dataSource(url, user, password).javaMigrations(new V10__encrypt_cccd(new PiiCipher(key))).target("19").load().migrate();
            try (Connection c = DriverManager.getConnection(url, user, password); Statement s = c.createStatement()) {
                int n = 0;
                for (String type : List.of("STUDENT", "STAFF", "PUBLIC")) {
                    n++;
                    s.execute("insert into member (id, full_name, email, member_type, status, password_hash, must_change_password,"
                            + " history_enabled, created_at, fee_paid_until) values (" + MEMBER.formatted(n) + ", 'M" + n + "', 'm" + n
                            + "@test.example', '" + type + "', 'ACTIVE', 'x', false, true, now(), date '2030-01-01')");
                }
            }

            try (Connection c = DriverManager.getConnection(url, user, password); Statement s = c.createStatement()) {
                s.execute("insert into title (id, isbn, title, authors, subjects) values (" + MEMBER.formatted(10) + ", '978', 'T', '{A}', '{S}')");
                for (int n = 11; n <= 12; n++) {
                    s.execute("insert into copy (id, title_id, barcode, status) values (" + MEMBER.formatted(n) + ", " + MEMBER.formatted(10)
                            + ", 'B" + n + "', 'LENDABLE')");
                }
                s.execute("insert into loan (id, copy_id, member_id, out_at, due_at) values (" + MEMBER.formatted(21) + ", " + MEMBER.formatted(11)
                        + ", " + MEMBER.formatted(1) + ", now() - interval '1 day', now() + interval '13 days')");
                s.execute("insert into loan (id, copy_id, member_id, out_at, due_at, returned_at) values (" + MEMBER.formatted(22) + ", "
                        + MEMBER.formatted(12) + ", " + MEMBER.formatted(1) + ", now() - interval '9 days', now(), now() - interval '8 days')");
                s.execute("insert into fine (id, loan_id, member_id, amount_vnd, assessed_at) values (" + MEMBER.formatted(51) + ", "
                        + MEMBER.formatted(22) + ", " + MEMBER.formatted(1) + ", 1000, now())");
                s.execute("insert into wallet_tx (id, member_id, amount_vnd, kind, balance_after, at) values (" + MEMBER.formatted(41) + ", "
                        + MEMBER.formatted(1) + ", 20000, 'TOPUP_CASH', 20000, now())");
                s.execute("insert into topup (id, member_id, amount_vnd, status, created_at, expires_at) values (" + MEMBER.formatted(42) + ", "
                        + MEMBER.formatted(1) + ", 20000, 'PENDING', now(), now() + interval '10 minutes')");
                s.execute("insert into reservation (id, title_id, member_id, placed_at, status) values (" + MEMBER.formatted(31) + ", "
                        + MEMBER.formatted(10) + ", " + MEMBER.formatted(2) + ", now() - interval '2 days', 'WAITING')");
                s.execute("insert into reservation (id, title_id, member_id, placed_at, status) values (" + MEMBER.formatted(32) + ", "
                        + MEMBER.formatted(10) + ", " + MEMBER.formatted(3) + ", now(), 'CANCELLED')");
            }

            Flyway.configure().dataSource(url, user, password).javaMigrations(new V10__encrypt_cccd(new PiiCipher(key))).load().migrate();

            try (Connection c = DriverManager.getConnection(url, user, password); Statement s = c.createStatement()) {
                assertEquals(List.of("t|f", "f|t", "f|f"), rows(s, "select discount_student || '|' || discount_staff from member order by id")
                        .stream().map(v -> v.replace("true", "t").replace("false", "f")).toList());
                // one ticket per open row, oldest first; nothing for a returned loan or a closed reservation
                assertEquals(List.of("RESERVATION|1", "DESK|2"), rows(s, "select source || '|' || number from ticket order by number"));
                assertEquals(List.of("f"), rows(s, "select settle from topup"));
                s.execute("insert into wallet_tx (id, member_id, amount_vnd, kind, balance_after, at) values (" + MEMBER.formatted(43) + ", "
                        + MEMBER.formatted(1) + ", -20000, 'REFUND_CASH', 0, now())");
                // V24: every old fine is an overdue one, no loan is lost, no title has a price of its own
                assertEquals(List.of("OVERDUE"), rows(s, "select kind from fine"));
                assertEquals(List.of("0"), rows(s, "select count(*) from loan where lost"));
                assertEquals(List.of("0"), rows(s, "select count(*) from title where replacement_price_vnd is not null"));
                s.execute("insert into fine (id, loan_id, member_id, amount_vnd, assessed_at, kind) values (" + MEMBER.formatted(52) + ", "
                        + MEMBER.formatted(22) + ", " + MEMBER.formatted(1) + ", 150000, now(), 'LOST')");
                s.execute("insert into wallet_tx (id, member_id, amount_vnd, kind, ref_id, balance_after, at) values (" + MEMBER.formatted(44) + ", "
                        + MEMBER.formatted(1) + ", 150000, 'CHARGE_REFUND', " + MEMBER.formatted(52) + ", 150000, now())");
            }
        }
    }

    private static List<String> rows(Statement s, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (ResultSet r = s.executeQuery(sql)) {
            while (r.next()) {
                out.add(r.getString(1));
            }
        }
        return out;
    }
}
