package shelftap.server.catalog;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import shelftap.server.web.PageDto;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/** Read side of the catalog. Every value reaches SQL as a bind parameter; the search text is also LIKE-escaped. */
@Component
public class Catalog {
    public record TitleSummary(UUID titleId, String isbn, String title, List<String> authors, List<String> subjects,
                               String coverUrl, int copiesAvailable) {
    }

    public record TitleDetail(UUID titleId, String isbn, String title, List<String> authors, List<String> subjects,
                              String coverUrl, int copiesAvailable, int copiesTotal) {
    }

    /** One book of the catalog copy the app keeps for offline search: a {@link TitleSummary} without availability, which changes too often. */
    public record Entry(UUID titleId, String isbn, String title, List<String> authors, List<String> subjects, String coverUrl) {
    }

    public record Chunk(String version, List<Entry> items, UUID next) {
    }

    /** Below every real id, so the first chunk starts at the beginning (a null bind parameter has no type for Postgres). */
    private static final UUID FIRST = new UUID(0, 0);
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{Mn}+");

    /** Lendable, not out, and not held for a reservation. */
    private static final String AVAILABLE = """
            (select count(*) from copy c where c.title_id = t.id and c.status = 'LENDABLE'
               and not exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null)
               and not exists (select 1 from reservation r where r.held_copy_id = c.id and r.status = 'READY'))""";

    private final JdbcClient jdbc;

    Catalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The search filter on the folded text; parameters {@code :q} (folded search text) and {@code :p} ({@link #likePattern}). */
    private static final String MATCH = """
            (:q = '' or shelftap_fold(t.title) like :p escape '\\'
               or shelftap_fold(t.isbn) like :p escape '\\'
               or shelftap_fold(array_to_string(t.authors, ' ')) like :p escape '\\'
               or shelftap_fold(array_to_string(t.subjects, ' ')) like :p escape '\\')""";

    /** {@code %q%} for an already folded {@code q}, with its LIKE wildcards escaped. */
    public static String likePattern(String folded) {
        return "%" + escapeLike(folded) + "%";
    }

    /** The count behind a search's {@code total}, for a folded search text. Public for the search benchmark's EXPLAIN. */
    public static String countSql(String folded) {
        return "select count(*) from title t where " + MATCH;
    }

    /** One page of a search, for a folded search text; parameters {@code :q}, {@code :p}, {@code :size}, {@code :offset}. */
    public static String pageSql(String folded) {
        return "select t.id, t.isbn, t.title, t.authors, t.subjects, t.cover_url, " + AVAILABLE + " as available from title t where "
                + MATCH + " order by t.title, t.id limit :size offset :offset";
    }

    public PageDto<TitleSummary> search(String q, int page, int size) {
        String folded = fold(q);
        String pattern = likePattern(folded);
        long total = jdbc.sql(countSql(folded))
                .param("q", folded).param("p", pattern).query(Long.class).single();
        List<TitleSummary> items = jdbc.sql(pageSql(folded))
                .param("q", folded).param("p", pattern).param("size", size).param("offset", (long) page * size)
                .query((rs, n) -> new TitleSummary(rs.getObject("id", UUID.class), rs.getString("isbn"),
                        rs.getString("title"), strings(rs, "authors"), strings(rs, "subjects"),
                        rs.getString("cover_url"), rs.getInt("available")))
                .list();
        return new PageDto<>(items, page, size, total);
    }

    public Optional<TitleDetail> find(UUID titleId) {
        return jdbc.sql("select t.id, t.isbn, t.title, t.authors, t.subjects, t.cover_url, "
                        + AVAILABLE + " as available, (select count(*) from copy c where c.title_id = t.id) as total "
                        + "from title t where t.id = :id")
                .param("id", titleId)
                .query((rs, n) -> new TitleDetail(rs.getObject("id", UUID.class), rs.getString("isbn"),
                        rs.getString("title"), strings(rs, "authors"), strings(rs, "subjects"),
                        rs.getString("cover_url"), rs.getInt("available"), rs.getInt("total")))
                .optional();
    }

    /**
     * Changes whenever a title is added, edited or removed: the count plus the latest updated_at (V8 trigger). Edits always move
     * updated_at forward, so the pair cannot come back to an earlier value.
     */
    public String version() {
        return jdbc.sql("select count(*) || '-' || coalesce(floor(extract(epoch from max(updated_at)) * 1000000)::bigint, 0) from title")
                .query(String.class).single();
    }

    /** Up to {@code size} titles after {@code after} (null: from the start), in id order. */
    public List<Entry> entries(UUID after, int size) {
        return jdbc.sql("select id, isbn, title, authors, subjects, cover_url from title where id > :after order by id limit :size")
                .param("after", after == null ? FIRST : after).param("size", size)
                .query((rs, n) -> new Entry(rs.getObject("id", UUID.class), rs.getString("isbn"), rs.getString("title"),
                        strings(rs, "authors"), strings(rs, "subjects"), rs.getString("cover_url")))
                .list();
    }

    public boolean exists(UUID titleId) {
        return jdbc.sql("select count(*) from title where id = :id").param("id", titleId).query(Long.class).single() > 0;
    }

    /** Folds case and Vietnamese/Unicode diacritics (incl. đ/Đ -> d) to match {@code shelftap_fold} in SQL. */
    public static String fold(String s) {
        String replaced = (s == null ? "" : s).replace('đ', 'd').replace('Đ', 'D');
        return COMBINING_MARKS.matcher(Normalizer.normalize(replaced, Normalizer.Form.NFD)).replaceAll("")
                .toLowerCase(Locale.ROOT);
    }

    private static String escapeLike(String q) {
        return q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static List<String> strings(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return List.of((String[]) array.getArray());
    }
}
