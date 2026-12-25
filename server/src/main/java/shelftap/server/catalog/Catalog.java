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
                              String coverUrl, int copiesAvailable, int copiesTotal, Integer replacementPriceVnd) {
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
    static final String AVAILABLE = """
            (select count(*) from copy c where c.title_id = t.id and c.status = 'LENDABLE'
               and not exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null)
               and not exists (select 1 from reservation r where r.held_copy_id = c.id and r.status = 'READY'))""";

    private final JdbcClient jdbc;

    Catalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The search filter on the folded text (parameter {@code :p}, {@link #likePattern}). Each side is written exactly as an index
     * expression of V16 (a trigram GIN index per field), so a search of 3 or more characters reads those indexes. An empty search
     * has no filter at all (see {@link #where}): a {@code :q = ''} test inside the filter would keep a generic plan from using them.
     */
    private static final String MATCH = """
            (shelftap_fold(t.title) like :p escape '\\'
               or shelftap_fold(t.isbn) like :p escape '\\'
               or shelftap_fold(shelftap_join(t.authors)) like :p escape '\\'
               or shelftap_fold(shelftap_join(t.subjects)) like :p escape '\\')""";

    /**
     * The same filter in a form no index matches ({@code || ''} and {@code array_to_string} change no value). A pattern under 3
     * characters has no trigram, so a trigram index can only hand back every row; the planner still picks it, and measured slower than
     * reading the table. Such a search reads the table, as it did before the indexes.
     */
    private static final String MATCH_SCAN = """
            (shelftap_fold(t.title || '') like :p escape '\\'
               or shelftap_fold(t.isbn || '') like :p escape '\\'
               or shelftap_fold(array_to_string(t.authors, ' ')) like :p escape '\\'
               or shelftap_fold(array_to_string(t.subjects, ' ')) like :p escape '\\')""";

    /** Shorter than this, a search text yields no trigram (pg_trgm takes them from runs of 3 characters of the LIKE pattern). */
    private static final int TRIGRAM = 3;

    private static boolean isShort(String folded) {
        return !folded.isEmpty() && folded.codePointCount(0, folded.length()) < TRIGRAM;
    }

    private static String where(String folded) {
        if (folded.isEmpty()) {
            return "";
        }
        return " where " + (isShort(folded) ? MATCH_SCAN : MATCH);
    }

    /**
     * Pages go by title, then id ({@code title_order_ix}). A short search orders by a copy of the title so that index is not walked
     * either: for a rare match the planner walked it nearly to the end. Same order, same collation.
     */
    private static String orderBy(String folded) {
        return isShort(folded) ? " order by (t.title || ''), t.id" : " order by t.title, t.id";
    }

    /** {@code %q%} for an already folded {@code q}, with its LIKE wildcards escaped. */
    public static String likePattern(String folded) {
        return "%" + escapeLike(folded) + "%";
    }

    /** The count behind a search's {@code total}, for a folded search text; parameter {@code :p} (none for an empty search). */
    public static String countSql(String folded) {
        return "select count(*) from title t" + where(folded);
    }

    /** One page of a search, for a folded search text; parameters {@code :p} (none for an empty search), {@code :size}, {@code :offset}. */
    public static String pageSql(String folded) {
        return "select t.id, t.isbn, t.title, t.authors, t.subjects, t.cover_url, " + AVAILABLE + " as available from title t"
                + where(folded) + orderBy(folded) + " limit :size offset :offset";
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
        return jdbc.sql("select t.id, t.isbn, t.title, t.authors, t.subjects, t.cover_url, t.replacement_price_vnd, "
                        + AVAILABLE + " as available, (select count(*) from copy c where c.title_id = t.id) as total "
                        + "from title t where t.id = :id")
                .param("id", titleId)
                .query((rs, n) -> new TitleDetail(rs.getObject("id", UUID.class), rs.getString("isbn"),
                        rs.getString("title"), strings(rs, "authors"), strings(rs, "subjects"),
                        rs.getString("cover_url"), rs.getInt("available"), rs.getInt("total"),
                        rs.getObject("replacement_price_vnd", Integer.class)))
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

    private static final Pattern ISBN = Pattern.compile("\\d{9}[0-9X]|\\d{13}");

    /** The title a scanned code names: a copy's barcode, else an ISBN-10 or -13 (stored with or without hyphens). */
    public Optional<UUID> lookup(String code) {
        Optional<UUID> copy = jdbc.sql("select title_id from copy where barcode = :code").param("code", code).query(UUID.class).optional();
        String isbn = code.toUpperCase(Locale.ROOT);
        if (copy.isPresent() || !ISBN.matcher(isbn).matches()) {
            return copy;
        }
        return jdbc.sql("select id from title where replace(isbn, '-', '') = :isbn order by id limit 1")
                .param("isbn", isbn).query(UUID.class).optional();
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
