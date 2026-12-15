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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * V10 on a database that already holds members (the integration tests start from an empty one): every plaintext CCCD becomes
 * ciphertext plus blind index, the plaintext column and its index are gone, and the unique rule still holds on the index.
 */
class EncryptCccdMigrationTest {
    static final List<String> CCCDS = List.of("001203004005", "079188009999", "036300000123");

    @Test
    void existingCccdsAreEncryptedAndThePlaintextColumnDropped() throws Exception {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        PiiCipher pii = new PiiCipher(key);
        try (PostgreSQLContainer db = new PostgreSQLContainer("postgres:17-alpine")) {
            db.start();
            String url = db.getJdbcUrl(), user = db.getUsername(), password = db.getPassword();

            Flyway.configure().dataSource(url, user, password).target("9").load().migrate();
            try (Connection c = DriverManager.getConnection(url, user, password); Statement s = c.createStatement()) {
                int i = 0;
                for (String cccd : CCCDS) {
                    s.execute("insert into member (id, full_name, email, date_of_birth, cccd, phone, member_type, status, password_hash,"
                            + " must_change_password, history_enabled, created_at, fee_paid_until) values (gen_random_uuid(), 'M" + i
                            + "', 'm" + i + "@test.example', date '2000-01-01', '" + cccd + "', '0900000000', 'PUBLIC', 'ACTIVE', 'x',"
                            + " false, true, now(), date '2030-01-01')");
                    i++;
                }
            }

            Flyway.configure().dataSource(url, user, password).javaMigrations(new V10__encrypt_cccd(pii)).load().migrate();

            try (Connection c = DriverManager.getConnection(url, user, password); Statement s = c.createStatement()) {
                try (ResultSet cols = s.executeQuery("select count(*) from information_schema.columns where table_name = 'member' and column_name = 'cccd'")) {
                    cols.next();
                    assertEquals(0, cols.getInt(1), "plaintext column dropped");
                }
                List<String> decrypted = new ArrayList<>();
                try (ResultSet rows = s.executeQuery("select cccd_enc, cccd_idx from member order by full_name")) {
                    while (rows.next()) {
                        String cccd = pii.decrypt(rows.getBytes(1));
                        assertArrayEquals(pii.index(cccd), rows.getBytes(2));
                        decrypted.add(cccd);
                    }
                }
                assertEquals(CCCDS, decrypted);
                byte[] taken = pii.index(CCCDS.get(0));
                assertThrows(java.sql.SQLException.class, () -> {
                    try (var p = c.prepareStatement("update member set cccd_idx = ? where full_name = 'M1'")) {
                        p.setBytes(1, taken);
                        p.executeUpdate();
                    }
                }, "two members cannot share a CCCD");
            }
        }
    }
}
