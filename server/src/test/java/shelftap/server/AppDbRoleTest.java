package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server's database role changes rows and nothing else (AppDbRole): a SQL flaw in the server cannot drop or alter a table,
 * switch off the audit or ledger trigger, truncate, or touch the migration history. Every other integration test runs as this
 * role too, so they show the server still works with it.
 */
class AppDbRoleTest extends IntegrationTest {
    @Test
    void theServerConnectsAsAnUnprivilegedRoleThatOwnsNothing() {
        assertEquals(APP_DB_USER, jdbc.sql("select current_user").query(String.class).single());
        assertFalse(jdbc.sql("select rolsuper or rolcreaterole or rolcreatedb or rolbypassrls from pg_roles where rolname = current_user")
                .query(Boolean.class).single());
        assertEquals(0L, jdbc.sql("select count(*) from pg_tables where schemaname = 'public' and tableowner = current_user")
                .query(Long.class).single());
    }

    @Test
    void itCannotChangeTheSchemaOrSwitchOffTheTriggers() {
        assertDenied("drop table title");
        assertDenied("alter table member add column x int");
        assertDenied("create table probe (id int)");
        assertDenied("alter table audit_log disable trigger audit_log_no_change");
        assertDenied("alter table wallet_tx disable trigger wallet_tx_append_only");
        assertDenied("drop trigger audit_log_no_change on audit_log");
        assertDenied("create or replace function audit_log_immutable() returns trigger as $$ begin return new; end; $$ language plpgsql");
    }

    @Test
    void itCannotTruncateOrDeleteTheLogsOrReadTheMigrationHistory() {
        assertDenied("truncate audit_log");
        assertDenied("truncate member cascade");
        assertDenied("delete from audit_log");
        assertDenied("delete from wallet_tx");
        assertDenied("update wallet_tx set amount_vnd = 0");
        assertDenied("select count(*) from flyway_schema_history");
    }

    @Test
    void itCanStillChangeRows() {
        for (String grant : new String[] {"loan:select", "loan:insert", "loan:update", "loan:delete", "audit_log:insert", "audit_log:update",
                "wallet_tx:insert", "wallet_tx:select", "loan_report:select", "loan_report:insert", "loan_report:update"}) {
            String[] g = grant.split(":");
            assertTrue(jdbc.sql("select has_table_privilege(current_user, :t, :p)").param("t", g[0]).param("p", g[1])
                    .query(Boolean.class).single(), grant);
        }
    }

    private void assertDenied(String sql) {
        DataAccessException e = assertThrows(DataAccessException.class, () -> jdbc.sql(sql).update(), sql);
        String message = String.valueOf(e.getMostSpecificCause().getMessage());
        assertTrue(message.contains("permission denied") || message.contains("must be owner"), sql + ": " + message);
    }
}
