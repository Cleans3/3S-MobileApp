package shelftap.server;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.TestPropertySource;
import shelftap.server.auth.RefreshTokenRepository;
import shelftap.server.loan.LoanService;
import shelftap.server.loan.ReservationService;
import shelftap.server.security.SessionRevokedFilter;
import shelftap.server.web.UserRateLimitFilter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Cost of three security measures, measured on a real PostgreSQL (Testcontainers) through MockMvc. Not part of the normal
 * suite: it runs only when the environment variable SHELFTAP_BENCH=1 is set. Output goes to the console and to
 * build/security-cost/&lt;test&gt;.txt. MockMvc has no network or Tomcat, so absolute numbers are lower than a phone would see;
 * the comparison between the modes is what matters.
 */
@EnabledIfEnvironmentVariable(named = "SHELFTAP_BENCH", matches = "1")
@TestPropertySource(properties = "shelftap.rate-limit.user-max-requests=100000000")
class SecurityCostBenchmark extends IntegrationTest {
    @Autowired
    FilterChainProxy proxy;
    @Autowired
    RefreshTokenRepository refreshTokens;
    @Autowired
    LoanService loanService;
    @Autowired
    ReservationService reservationService;

    // ---------------------------------------------------------------- 1. SessionRevokedFilter (and the per-user limiter)

    @Test
    void filterCost() throws Exception {
        List<Filter> chain = null;
        for (SecurityFilterChain c : proxy.getFilterChains()) {
            for (Filter f : c.getFilters()) {
                if (f instanceof SessionRevokedFilter) {
                    chain = c.getFilters();
                }
            }
        }
        if (chain == null) {
            throw new AssertionError("no chain holds SessionRevokedFilter");
        }
        Filter revoked = chain.stream().filter(f -> f instanceof SessionRevokedFilter).findFirst().orElseThrow();
        Filter limiter = chain.stream().filter(f -> f instanceof UserRateLimitFilter).findFirst().orElseThrow();
        int revokedAt = chain.indexOf(revoked);
        int limiterAt = chain.indexOf(limiter);

        Account account = newMember();
        Session me = login(account);
        // one loan, so the endpoint returns a row and not an empty list
        assertEquals(201, post("/api/loans", Map.of("tagId", newTitle(1).tagIds().get(0)), me.access()).status());
        assertEquals(200, get("/api/me/loans", me.access()).status());

        String[] modes = {"both filters (as shipped)", "without SessionRevokedFilter", "without UserRateLimitFilter", "without either"};
        int warm = 500;
        int blocks = 10;
        int perBlock = 100;
        List<List<Long>> samples = new ArrayList<>();
        for (int i = 0; i < modes.length; i++) {
            samples.add(new ArrayList<>());
        }
        for (int m = 0; m < modes.length; m++) {
            setMode(chain, revoked, limiter, revokedAt, limiterAt, m);
            for (int i = 0; i < warm; i++) {
                assertEquals(200, get("/api/me/loans", me.access()).status());
            }
        }
        for (int b = 0; b < blocks; b++) {
            for (int k = 0; k < modes.length; k++) {
                int m = (b + k) % modes.length; // rotate the order so a slow minute does not land on one mode
                setMode(chain, revoked, limiter, revokedAt, limiterAt, m);
                for (int i = 0; i < perBlock; i++) {
                    long t0 = System.nanoTime();
                    int status = get("/api/me/loans", me.access()).status();
                    long dt = System.nanoTime() - t0;
                    assertEquals(200, status);
                    samples.get(m).add(dt);
                }
            }
        }
        setMode(chain, revoked, limiter, revokedAt, limiterAt, 0);

        // the lookup alone, outside the web layer (each call takes a connection and runs the query)
        UUID family = UUID.fromString(claims(me.access()).get("sid").asString());
        for (int i = 0; i < 500; i++) {
            refreshTokens.existsByFamilyIdAndRevokedAtIsNotNull(family);
        }
        List<Long> lookup = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            long t0 = System.nanoTime();
            refreshTokens.existsByFamilyIdAndRevokedAtIsNotNull(family);
            lookup.add(System.nanoTime() - t0);
        }

        StringBuilder out = new StringBuilder("GET /api/me/loans, one signed-in member, sequential, MockMvc + PostgreSQL 17 (Testcontainers)\n");
        out.append("per mode: ").append(warm).append(" warm-up + ").append(blocks * perBlock).append(" measured, ms\n");
        for (int m = 0; m < modes.length; m++) {
            out.append(String.format("%-32s %s%n", modes[m], stats(samples.get(m))));
        }
        out.append(String.format("%-32s %s%n", "lookup alone (repository)", stats(lookup)));
        report("filterCost", out.toString());
    }

    private static void setMode(List<Filter> chain, Filter revoked, Filter limiter, int revokedAt, int limiterAt, int mode) {
        boolean wantRevoked = mode == 0 || mode == 2;
        boolean wantLimiter = mode == 0 || mode == 1;
        sync(chain, revoked, revokedAt, wantRevoked);
        sync(chain, limiter, limiterAt, wantLimiter);
    }

    private static void sync(List<Filter> chain, Filter filter, int index, boolean wanted) {
        boolean present = chain.contains(filter);
        if (wanted && !present) {
            chain.add(Math.min(index, chain.size()), filter);
        } else if (!wanted && present) {
            chain.remove(filter);
        }
    }

    // ---------------------------------------------------------------- 2. row locks around reservations and checkout

    @Test
    void checkoutContention() throws Exception {
        StringBuilder out = new StringBuilder("self-checkout by N members at once (POST /api/loans via MockMvc), latency per call in ms\n");
        for (int n : new int[]{10, 20}) {
            List<Account> accounts = new ArrayList<>();
            List<Session> sessions = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Account a = newMember();
                accounts.add(a);
                sessions.add(login(a));
            }
            for (String scenario : new String[]{"same tag", "same title, own copy each", "own title each"}) {
                List<Long> latencies = new ArrayList<>();
                List<Long> walls = new ArrayList<>();
                int warm = 5;
                int rounds = 40;
                int won = 0;
                for (int round = 0; round < warm + rounds; round++) {
                    List<String> tags = new ArrayList<>();
                    switch (scenario) {
                        case "same tag" -> {
                            String tag = newTitle(1).tagIds().get(0);
                            for (int i = 0; i < n; i++) {
                                tags.add(tag);
                            }
                        }
                        case "same title, own copy each" -> tags.addAll(newTitle(n).tagIds());
                        default -> {
                            for (int i = 0; i < n; i++) {
                                tags.add(newTitle(1).tagIds().get(0));
                            }
                        }
                    }
                    List<Callable<long[]>> jobs = new ArrayList<>();
                    for (int i = 0; i < n; i++) {
                        Session s = sessions.get(i);
                        String tag = tags.get(i);
                        jobs.add(() -> {
                            long t0 = System.nanoTime();
                            Res r = checkout(s, tag);
                            return new long[]{System.nanoTime() - t0, r.status(), r.status() == 201 ? 1 : 0};
                        });
                    }
                    long wall0 = System.nanoTime();
                    List<long[]> results = raceTimed(jobs);
                    long wall = System.nanoTime() - wall0;
                    for (long[] r : results) {
                        if (r[1] >= 500) {
                            throw new AssertionError("HTTP " + r[1] + " in " + scenario);
                        }
                    }
                    if (round >= warm) {
                        results.forEach(r -> latencies.add(r[0]));
                        walls.add(wall);
                        won += results.stream().filter(r -> r[2] == 1).count();
                    }
                    giveBackAll(accounts);
                }
                out.append(String.format("N=%-2d %-28s calls=%d wins/round=%.1f%n   per call %s%n   per round (all N done) %s%n",
                        n, scenario, latencies.size(), won / (double) rounds, stats(latencies), stats(walls)));
            }
        }
        report("checkoutContention", out.toString());
    }

    /** Returns of N loans at once; with and without a queue of waiting reservations on the title. */
    @Test
    void returnContention() throws Exception {
        StringBuilder out = new StringBuilder("N desks return N loans at once (LoanService.checkIn, promotes the next waiting reservation), latency per call in ms\n");
        for (int n : new int[]{10, 20}) {
            List<Account> borrowers = new ArrayList<>();
            List<Session> sessions = new ArrayList<>();
            List<Account> reservers = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Account a = newMember();
                borrowers.add(a);
                sessions.add(login(a));
                reservers.add(newMember());
            }
            for (String scenario : new String[]{"same title, no queue", "same title, N waiting", "own title each, 1 waiting each"}) {
                List<Long> latencies = new ArrayList<>();
                List<Long> walls = new ArrayList<>();
                int warm = 5;
                int rounds = 40;
                for (int round = 0; round < warm + rounds; round++) {
                    List<UUID> loanIds = new ArrayList<>();
                    if (scenario.startsWith("same")) {
                        TitleFixture book = newTitle(n);
                        for (int i = 0; i < n; i++) {
                            Res r = checkout(sessions.get(i), book.tagIds().get(i));
                            assertEquals(201, r.status());
                            loanIds.add(UUID.fromString(r.body().get("loanId").asString()));
                        }
                        if (scenario.endsWith("N waiting")) {
                            for (int i = 0; i < n; i++) {
                                reservationService.reserve(reservers.get(i).id(), book.titleId(), false);
                            }
                        }
                    } else {
                        for (int i = 0; i < n; i++) {
                            TitleFixture book = newTitle(1);
                            Res r = checkout(sessions.get(i), book.tagIds().get(0));
                            assertEquals(201, r.status());
                            loanIds.add(UUID.fromString(r.body().get("loanId").asString()));
                            reservationService.reserve(reservers.get(i).id(), book.titleId(), false);
                        }
                    }
                    List<Callable<long[]>> jobs = new ArrayList<>();
                    for (UUID id : loanIds) {
                        jobs.add(() -> {
                            long t0 = System.nanoTime();
                            loanService.checkIn(id);
                            return new long[]{System.nanoTime() - t0, 200, 0};
                        });
                    }
                    long wall0 = System.nanoTime();
                    List<long[]> results = raceTimed(jobs);
                    long wall = System.nanoTime() - wall0;
                    if (round >= warm) {
                        results.forEach(r -> latencies.add(r[0]));
                        walls.add(wall);
                    }
                }
                out.append(String.format("N=%-2d %-32s calls=%d%n   per call %s%n   per round (all N done) %s%n",
                        n, scenario, latencies.size(), stats(latencies), stats(walls)));
            }
        }
        report("returnContention", out.toString());
    }

    // ---------------------------------------------------------------- helpers

    Res checkout(Session who, String tagId) throws Exception {
        return post("/api/loans", Map.of("tagId", tagId), who.access());
    }

    /** Gives back every open loan of these members, so the next round starts below the loan limit (not timed). */
    private void giveBackAll(List<Account> accounts) {
        for (Account a : accounts) {
            for (UUID loan : jdbc.sql("select id from loan where member_id = :m and returned_at is null").param("m", a.id()).query(UUID.class).list()) {
                loanService.checkIn(loan);
            }
        }
    }

    /** Starts all jobs behind one latch; each returns {nanos, status, flag}. */
    private static List<long[]> raceTimed(List<Callable<long[]>> jobs) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(jobs.size());
        try {
            CountDownLatch ready = new CountDownLatch(jobs.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<long[]>> futures = new ArrayList<>();
            for (Callable<long[]> job : jobs) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return job.call();
                }));
            }
            ready.await();
            go.countDown();
            List<long[]> out = new ArrayList<>();
            for (Future<long[]> f : futures) {
                out.add(f.get(60, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    static String stats(List<Long> nanos) {
        List<Long> sorted = new ArrayList<>(nanos);
        Collections.sort(sorted);
        double mean = sorted.stream().mapToLong(Long::longValue).average().orElse(0) / 1e6;
        return String.format("n=%d  median %.3f  p95 %.3f  min %.3f  max %.3f  mean %.3f", sorted.size(),
                at(sorted, 0.50), at(sorted, 0.95), sorted.get(0) / 1e6, sorted.get(sorted.size() - 1) / 1e6, mean);
    }

    private static double at(List<Long> sorted, double q) {
        int i = (int) Math.min(sorted.size() - 1, Math.ceil(q * sorted.size()) - 1);
        return sorted.get(Math.max(i, 0)) / 1e6;
    }

    private static void report(String name, String text) throws IOException {
        System.out.println("=== " + name + " @ " + Instant.now() + "\n" + text);
        Path dir = Path.of("build", "security-cost");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(name + ".txt"), text);
    }
}
