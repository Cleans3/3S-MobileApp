package shelftap.server.member;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

/**
 * Encrypts every stored CCCD and drops the plaintext column. A Java migration because the key comes from {@code SHELFTAP_PII_KEY}, which
 * SQL does not see; Spring Boot hands Flyway every {@code JavaMigration} bean. Runs once, in the same transaction as its schema change.
 */
@Component
public class V10__encrypt_cccd extends BaseJavaMigration {
    private final PiiCipher pii;

    public V10__encrypt_cccd(PiiCipher pii) {
        this.pii = pii;
    }

    @Override
    public void migrate(Context context) throws Exception {
        Connection db = context.getConnection();
        try (Statement s = db.createStatement()) {
            s.execute("alter table member add column cccd_enc bytea, add column cccd_idx bytea");
        }
        try (Statement read = db.createStatement();
             ResultSet rows = read.executeQuery("select id, cccd from member");
             PreparedStatement write = db.prepareStatement("update member set cccd_enc = ?, cccd_idx = ? where id = ?")) {
            while (rows.next()) {
                String cccd = rows.getString("cccd");
                write.setBytes(1, pii.encrypt(cccd));
                write.setBytes(2, pii.index(cccd));
                write.setObject(3, rows.getObject("id", UUID.class));
                write.addBatch();
            }
            write.executeBatch();
        }
        try (Statement s = db.createStatement()) {
            s.execute("alter table member alter column cccd_enc set not null, alter column cccd_idx set not null");
            s.execute("create unique index member_cccd_idx_uq on member (cccd_idx)");
            s.execute("drop index member_cccd_uq");
            s.execute("alter table member drop column cccd");
        }
    }
}
