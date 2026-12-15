package shelftap.server.config;

import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * The server's own database role can read and write rows and nothing else. Flyway migrates as the owner
 * ({@code spring.flyway.user}); the running server connects as {@code spring.datasource.username}, a role this callback creates
 * or updates after every migrate: it may log in with the configured password, use the schema, and select, insert, update and
 * delete rows. It owns nothing, so a SQL flaw cannot drop or alter a table, disable the audit or ledger trigger, or truncate a
 * table. The grants are re-applied on every start, so a table added by a later migration is covered without its own grant.
 * Narrower than DML on all tables: no DELETE on {@code audit_log}, no UPDATE or DELETE on {@code wallet_tx} (their triggers
 * refuse them as well), nothing on {@code flyway_schema_history}.
 * When both names are the same (a local setup without an app role) the callback does nothing and the server runs as the owner.
 */
@Component
public class AppDbRole implements Callback {
    private static final Logger log = LoggerFactory.getLogger(AppDbRole.class);

    private final String appUser;
    private final String appPassword;
    private final String ownerUser;

    public AppDbRole(@Value("${spring.datasource.username}") String appUser,
                     @Value("${spring.datasource.password:}") String appPassword,
                     @Value("${spring.flyway.user:${spring.datasource.username}}") String ownerUser) {
        this.appUser = appUser;
        this.appPassword = appPassword;
        this.ownerUser = ownerUser;
    }

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.AFTER_MIGRATE;
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return true;
    }

    @Override
    public void handle(Event event, Context context) {
        if (appUser.equals(ownerUser)) {
            log.warn("The server connects to the database as the owner {}: set SHELFTAP_DB_APP_USER and SHELFTAP_DB_APP_PASSWORD "
                    + "so it runs with a role that can change rows only", ownerUser);
            return;
        }
        if (appPassword.length() < 16) {
            throw new IllegalStateException("SHELFTAP_DB_APP_PASSWORD must have at least 16 characters");
        }
        try {
            apply(context.getConnection());
        } catch (SQLException e) {
            throw new IllegalStateException("could not set up the database role " + appUser, e);
        }
    }

    private void apply(Connection db) throws SQLException {
        boolean exists;
        try (PreparedStatement q = db.prepareStatement("select 1 from pg_roles where rolname = ?")) {
            q.setString(1, appUser);
            try (ResultSet r = q.executeQuery()) {
                exists = r.next();
            }
        }
        // DDL takes no bind parameters: format() quotes the name (%I) and the password (%L) on the server.
        run(db, format(db, exists
                ? "select format('alter role %I with login nosuperuser nocreatedb nocreaterole noreplication nobypassrls password %L', ?::text, ?::text)"
                : "select format('create role %I with login nosuperuser nocreatedb nocreaterole noreplication nobypassrls password %L', ?::text, ?::text)",
                appUser, appPassword));
        run(db, format(db, "select format('grant connect on database %I to %I', current_database(), ?::text)", appUser));
        String role = format(db, "select format('%I', ?::text)", appUser);
        try (Statement s = db.createStatement()) {
            s.execute("revoke create on schema public from " + role);
            s.execute("grant usage on schema public to " + role);
            s.execute("grant select, insert, update, delete on all tables in schema public to " + role);
            s.execute("revoke truncate, references, trigger on all tables in schema public from " + role);
            s.execute("revoke all on flyway_schema_history from " + role);
            s.execute("revoke delete on audit_log from " + role);
            s.execute("revoke update, delete on wallet_tx from " + role);
            s.execute("grant usage, select on all sequences in schema public to " + role);
        }
        log.info("Database role {} may change rows only", appUser);
    }

    private static String format(Connection db, String query, String... args) throws SQLException {
        try (PreparedStatement q = db.prepareStatement(query)) {
            for (int i = 0; i < args.length; i++) {
                q.setString(i + 1, args[i]);
            }
            try (ResultSet r = q.executeQuery()) {
                r.next();
                return r.getString(1);
            }
        }
    }

    private static void run(Connection db, String sql) throws SQLException {
        try (Statement s = db.createStatement()) {
            s.execute(sql);
        }
    }

    @Override
    public String getCallbackName() {
        return "shelftap-app-db-role";
    }
}
