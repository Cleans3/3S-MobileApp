package shelftap.server;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import shelftap.server.catalog.Catalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Cost of the catalog search on 100,000 titles in a real PostgreSQL 17 (Testcontainers), called through {@link Catalog} so the number is
 * the database work plus the mapping, without HTTP. The search text is folded (case, diacritics) as {@link Catalog#search} folds it. Runs only with SHELFTAP_BENCH=1. Writes build/search-cost/search.txt: for each query,
 * the median, p95 and min-max of 30 timed calls after 5 warm-up calls, the total it finds, and the plan of its page query
 * (EXPLAIN ANALYZE, BUFFERS) and of its count query; then the size of the title table and of its indexes.
 */
@EnabledIfEnvironmentVariable(named = "SHELFTAP_BENCH", matches = "1")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SearchCostBenchmark extends IntegrationTest {
    static final int TITLES = 100_000;
    static final int WARMUP = 5;
    static final int RUNS = 30;
    /** Empty (the catalog's first page), one and two letters (no trigram), one word, two words, a whole ISBN, a subject, an author. */
    static final List<String> QUERIES = List.of("", "a", "ab", "nam", "nam cao", "9780000054321", "khoa học", "tác giả 4242");

    @Autowired
    Catalog catalog;

    @BeforeAll
    void seed() {
        jdbc.sql("""
                insert into title (id, isbn, title, authors, subjects, cover_url)
                select gen_random_uuid(),
                       '978' || lpad(i::text, 10, '0'),
                       (array['Tuyển tập','Giáo trình','Nhập môn','Lịch sử','Câu chuyện về','Bàn về'])[1 + i % 6]
                           || ' ' || (array['văn học','toán','vật lý','tin học','kinh tế','triết học','âm nhạc','địa lý'])[1 + (i / 6) % 8]
                           || ' tập ' || i,
                       case when i % 1000 = 0 then array['Nam Cao'] else array['Tác giả ' || (i % 5000)] end,
                       array[(array['Văn học Việt Nam','Khoa học','Lịch sử','Thiếu nhi','Kinh tế'])[1 + i % 5]],
                       null
                from generate_series(1, :n) as i""").param("n", TITLES).update();
        jdbc.sql("analyze title").update();
    }

    @AfterAll
    void unseed() {
        jdbc.sql("delete from title where isbn like '978%' and cover_url is null and not exists (select 1 from copy c where c.title_id = title.id)").update();
    }

    @Test
    void searchCost() throws IOException {
        StringBuilder out = new StringBuilder();
        out.append(String.format("titles in table: %d%n%n", jdbc.sql("select count(*) from title").query(Long.class).single()));
        out.append(String.format("%-16s %10s %10s %10s %10s %10s%n", "query", "found", "median ms", "p95 ms", "min ms", "max ms"));
        StringBuilder plans = new StringBuilder();
        for (String q : QUERIES) {
            for (int i = 0; i < WARMUP; i++) {
                catalog.search(q, 0, 20);
            }
            List<Double> ms = new ArrayList<>();
            long found = 0;
            for (int i = 0; i < RUNS; i++) {
                long t0 = System.nanoTime();
                found = catalog.search(q, 0, 20).total();
                ms.add((System.nanoTime() - t0) / 1e6);
            }
            Collections.sort(ms);
            out.append(String.format("%-16s %10d %10.2f %10.2f %10.2f %10.2f%n", "\"" + q + "\"", found,
                    ms.get(RUNS / 2), ms.get((int) Math.ceil(RUNS * 0.95) - 1), ms.get(0), ms.get(RUNS - 1)));
            plans.append("\n=== \"").append(q).append("\" ===\n");
            String folded = Catalog.fold(q);
            for (String sql : List.of(Catalog.countSql(folded), Catalog.pageSql(folded))) {
                plans.append("--- ").append(sql.startsWith("select count") ? "count" : "page").append('\n');
                jdbc.sql("explain (analyze, buffers) " + sql).param("q", folded).param("p", Catalog.likePattern(folded))
                        .param("size", 20).param("offset", 0L)
                        .query(String.class).list().forEach(line -> plans.append(line).append('\n'));
            }
        }
        out.append(String.format("%nsizes: table %s, indexes %s%n",
                jdbc.sql("select pg_size_pretty(pg_table_size('title'))").query(String.class).single(),
                jdbc.sql("select pg_size_pretty(pg_indexes_size('title'))").query(String.class).single()));
        jdbc.sql("select indexname || ': ' || pg_size_pretty(pg_relation_size(indexname::regclass)) from pg_indexes where tablename = 'title' order by indexname")
                .query(String.class).list().forEach(line -> out.append("  ").append(line).append('\n'));
        out.append(plans);
        Path file = Path.of("build/search-cost/search.txt");
        Files.createDirectories(file.getParent());
        Files.writeString(file, out.toString());
        System.out.println(out);
    }
}
