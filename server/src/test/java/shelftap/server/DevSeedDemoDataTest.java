package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import shelftap.server.config.LibraryCalendar;
import shelftap.server.dev.DevDemoData;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The dev demo data (DevSeed + DevDemoData) on a database that already has the V100 catalog and the DevSeed accounts, like the live
 * dev server: every screen has rows, and running the seed again adds nothing. Own container, so the demo rows never reach the other
 * tests' database. DevSeed itself runs at startup (the two passwords below turn it on); the tests call the demo seed again.
 */
@SpringBootTest
@ActiveProfiles({"test", "dev"})
@TestPropertySource(properties = {"SHELFTAP_DEV_LIBRARIAN_PASSWORD=librarian demo password", "SHELFTAP_DEV_MEMBER_PASSWORD=member demo password"})
class DevSeedDemoDataTest {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("shelftap.jwt.key", DevSeedDemoDataTest::randomKey);
        registry.add("shelftap.master.key", DevSeedDemoDataTest::randomKey);
        registry.add("shelftap.gate.key", DevSeedDemoDataTest::randomKey);
        registry.add("shelftap.pii.key", DevSeedDemoDataTest::randomKey);
    }

    static String randomKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    @Autowired
    JdbcClient jdbc;
    @Autowired
    DevDemoData demo;
    @Autowired
    LibraryCalendar calendar;

    long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    @Test
    void everyScreenHasRows() {
        assertTrue(count("select count(*) from title where cover_url like 'https://covers.openlibrary.org/%'") >= 40, "titles with a cover");
        assertEquals(1, count("select count(*) from title where title = 'Mắt biếc'"));
        assertTrue(count("select count(*) from title where isbn !~ '^97[89][0-9]{10}$'") <= 13, "only the made-up V100 ISBNs are not real ISBN-13");
        assertTrue(count("select count(*) from title where title = 'The Pragmatic Programmer' and cover_url is not null") == 1, "V100 title got a cover");
        assertTrue(count("select count(*) from copy where barcode like 'DEMO-%'") >= 100, "copies");
        assertTrue(count("select count(*) from loan where returned_at is null and due_at > now()") > 0, "current loans");
        assertTrue(count("select count(*) from loan where returned_at is null and due_at < now()") > 0, "overdue loans");
        assertTrue(count("select count(*) from loan where returned_at > now() - interval '30 days'") > 0, "returned in the last 30 days");
        assertTrue(count("select count(*) from loan where out_at > now() - interval '30 days'") > 0, "popular and active-member reports");
        assertTrue(count("select count(*) from fine where paid_at is null") > 0, "unpaid fines");
        assertTrue(count("select count(*) from fine where paid_at is not null") > 0, "paid fines");
        assertTrue(count("select count(*) from reservation where status = 'WAITING'") > 0, "waiting reservations");
        assertTrue(count("select count(*) from reservation where status = 'READY'") > 0, "ready reservations");
        assertEquals(4, count("select count(distinct kind) from wallet_tx"), "all four wallet kinds");
        assertEquals(3, count("select count(distinct status) from topup"), "pending, paid and expired top-ups");
    }

    @Test
    void everythingOpenHasItsTicket() {
        assertEquals(0, count("select count(*) from loan l where l.returned_at is null and not exists (select 1 from ticket k where k.loan_id = l.id)"));
        assertEquals(0, count("select count(*) from reservation r where r.status in ('WAITING', 'READY')"
                + " and not exists (select 1 from ticket k where k.reservation_id = r.id)"));
    }

    @Test
    void oneMemberLooksSelfRegistered() {
        assertEquals(1, jdbc.sql("select count(*) from member where email = 'moi.dangky@shelftap.test' and identity_verified = false and not discount_student and not discount_staff"
                + " and date_of_birth is null and cccd_enc is null and phone is null and fee_paid_until <= :today")
                .param("today", calendar.today()).query(Long.class).single());
        assertEquals(1, count("select count(*) from member where identity_verified = false"), "the others were verified at the desk");
    }

    @Test
    void theDataIsConsistent() {
        assertEquals(0, count("select count(*) from member m where m.balance_vnd <> coalesce((select sum(amount_vnd) from wallet_tx t where t.member_id = m.id), 0)"),
                "every balance is the sum of its ledger");
        assertEquals(0, count("select count(*) from (select member_id from loan where returned_at is null group by member_id having count(*) > 5) x"), "loan limit");
        assertEquals(0, count("select count(*) from reservation r where r.status = 'READY' and (r.held_copy_id is null or exists "
                + "(select 1 from loan l where l.copy_id = r.held_copy_id and l.returned_at is null))"), "a ready reservation holds a copy that is on the shelf");
        assertEquals(0, count("select count(*) from reservation r where r.status = 'WAITING' and exists "
                + "(select 1 from copy c where c.title_id = r.title_id and not exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null))"),
                "a title with a waiting reservation has every copy out");
        assertEquals(0, count("select count(*) from fine f join loan l on l.id = f.loan_id where f.member_id <> l.member_id"));
        assertEquals(0, count("select count(*) from fine where member_id = (select id from member where email = 'member@shelftap.test') and paid_at is null"),
                "the demo member owes nothing, so self-checkout works");
    }

    @Test
    void runningTheSeedAgainAddsNothing() {
        Map<String, Long> before = snapshot();
        demo.seed();
        demo.seed();
        assertEquals(before, snapshot());
    }

    private Map<String, Long> snapshot() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : List.of("title", "copy", "loan", "fine", "reservation", "wallet_tx", "topup", "member")) {
            counts.put(table, count("select count(*) from " + table));
        }
        counts.put("balances", count("select coalesce(sum(balance_vnd), 0) from member"));
        return counts;
    }
}
