package shelftap.server.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.audit.AuditService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.security.SecureRandom;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Catalog editing, staff only (SecurityConfig). Every value reaches SQL as a bind parameter. */
@RestController
@RequestMapping("/api/catalog")
class CatalogAdminController {
    record TitleRow(UUID titleId, String isbn, String title, List<String> authors, List<String> subjects,
                    long depositVnd, long priceVnd, int copiesTotal, int copiesAvailable) {
    }

    record CopyRow(UUID copyId, String barcode, String tagId, String shelf, String status, boolean onLoan) {
    }

    record TitleRequest(@NotBlank @Size(max = 17) @Pattern(regexp = "[0-9Xx-]{10,17}") String isbn,
                        @NotBlank @Size(max = 300) String title,
                        @NotEmpty @Size(max = 10) List<@NotBlank @Size(max = 100) String> authors,
                        @NotNull @Size(max = 10) List<@NotBlank @Size(max = 100) String> subjects,
                        @NotNull @Min(0) @Max(10_000_000) Long depositVnd,
                        @NotNull @Min(0) @Max(100_000_000) Long priceVnd) {
    }

    record NewCopyRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9-]{3,40}") String barcode,
                          @Pattern(regexp = "[0-9A-F]{16}") String tagId,
                          @Size(max = 30) String shelf) {
    }

    record CopyUpdateRequest(@Size(max = 30) String shelf,
                             @NotNull @Pattern(regexp = "LENDABLE|WITHDRAWN|LOST") String status) {
    }

    private static final String TITLE_SELECT = """
            select t.id, t.isbn, t.title, t.authors, t.subjects, t.deposit_vnd, t.price_vnd,
                   (select count(*) from copy c where c.title_id = t.id) as total,
                   (select count(*) from copy c where c.title_id = t.id and c.status = 'LENDABLE'
                       and not exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null)) as available
            from title t\s""";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final AuditService audit;

    CatalogAdminController(JdbcClient jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping("/titles")
    List<TitleRow> titles(@RequestParam(defaultValue = "") String q) {
        if (q.length() > 100) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "q too long");
        }
        String pattern = "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql(TITLE_SELECT + "where t.title ilike :p escape '\\' or t.isbn ilike :p escape '\\' "
                        + "or array_to_string(t.authors, ' ') ilike :p escape '\\' order by t.title, t.id limit 200")
                .param("p", pattern).query(CatalogAdminController::title).list();
    }

    @PostMapping("/titles")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    TitleRow addTitle(@Valid @RequestBody TitleRequest r) {
        requireFreeIsbn(r.isbn(), null);
        UUID id = UUID.randomUUID();
        write("insert into title (id, isbn, title, authors, subjects, deposit_vnd, price_vnd) "
                + "values (:id, :isbn, :title, :authors, :subjects, :deposit, :price)", id, r);
        audit.log("CATALOG_TITLE_ADD", id.toString(), "OK");
        return one(id);
    }

    @PutMapping("/titles/{titleId}")
    @Transactional
    TitleRow editTitle(@PathVariable UUID titleId, @Valid @RequestBody TitleRequest r) {
        one(titleId);
        requireFreeIsbn(r.isbn(), titleId);
        write("update title set isbn = :isbn, title = :title, authors = :authors, subjects = :subjects, "
                + "deposit_vnd = :deposit, price_vnd = :price where id = :id", titleId, r);
        audit.log("CATALOG_TITLE_EDIT", titleId.toString(), "OK");
        return one(titleId);
    }

    @GetMapping("/titles/{titleId}/copies")
    List<CopyRow> copies(@PathVariable UUID titleId) {
        one(titleId);
        return jdbc.sql(COPY_SELECT + "where c.title_id = :id order by c.barcode").param("id", titleId)
                .query(CatalogAdminController::copy).list();
    }

    /** A blank tag ID is generated: the simulated library has no physical tags to read it from. */
    @PostMapping("/titles/{titleId}/copies")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    CopyRow addCopy(@PathVariable UUID titleId, @Valid @RequestBody NewCopyRequest r) {
        one(titleId);
        String tagId = r.tagId();
        if (tagId == null) {
            byte[] random = new byte[6];
            RANDOM.nextBytes(random);
            tagId = HexFormat.of().withUpperCase().formatHex(random) + "04E0";
        }
        String barcode = r.barcode().toUpperCase(java.util.Locale.ROOT);
        long taken = jdbc.sql("select count(*) from copy where barcode = :barcode or tag_id = :tag")
                .param("barcode", barcode).param("tag", tagId).query(Long.class).single();
        if (taken > 0) {
            throw new ApiException(ErrorCode.CONFLICT, "barcode or tag ID already used");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into copy (id, title_id, barcode, tag_id, shelf, status) "
                        + "values (:id, :title, :barcode, :tag, :shelf, 'LENDABLE')")
                .param("id", id).param("title", titleId).param("barcode", barcode).param("tag", tagId)
                .param("shelf", r.shelf()).update();
        audit.log("CATALOG_COPY_ADD", id.toString(), "OK");
        return oneCopy(id);
    }

    /** A copy that is out cannot be withdrawn or marked lost: the loan closes first. */
    @PutMapping("/copies/{copyId}")
    @Transactional
    CopyRow editCopy(@PathVariable UUID copyId, @Valid @RequestBody CopyUpdateRequest r) {
        CopyRow before = oneCopy(copyId);
        if (before.onLoan() && !"LENDABLE".equals(r.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "the copy is on loan");
        }
        jdbc.sql("update copy set shelf = :shelf, status = :status where id = :id")
                .param("shelf", r.shelf()).param("status", r.status()).param("id", copyId).update();
        audit.log("CATALOG_COPY_EDIT", copyId.toString(), r.status());
        return oneCopy(copyId);
    }

    private static final String COPY_SELECT = """
            select c.id, c.barcode, c.tag_id, c.shelf, c.status,
                   exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null) as on_loan
            from copy c\s""";

    private void write(String sql, UUID id, TitleRequest r) {
        jdbc.sql(sql).param("id", id).param("isbn", r.isbn()).param("title", r.title().strip())
                .param("authors", r.authors().toArray(String[]::new)).param("subjects", r.subjects().toArray(String[]::new))
                .param("deposit", r.depositVnd()).param("price", r.priceVnd()).update();
    }

    private void requireFreeIsbn(String isbn, UUID self) {
        boolean taken = jdbc.sql("select id from title where isbn = :isbn").param("isbn", isbn)
                .query((rs, n) -> rs.getObject("id", UUID.class)).list().stream().anyMatch(id -> !id.equals(self));
        if (taken) {
            throw new ApiException(ErrorCode.CONFLICT, "isbn already used");
        }
    }

    private TitleRow one(UUID titleId) {
        return jdbc.sql(TITLE_SELECT + "where t.id = :id").param("id", titleId).query(CatalogAdminController::title)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "title not found"));
    }

    private CopyRow oneCopy(UUID copyId) {
        return jdbc.sql(COPY_SELECT + "where c.id = :id").param("id", copyId).query(CatalogAdminController::copy)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "copy not found"));
    }

    private static TitleRow title(ResultSet rs, int n) throws SQLException {
        return new TitleRow(rs.getObject("id", UUID.class), rs.getString("isbn"), rs.getString("title"),
                strings(rs, "authors"), strings(rs, "subjects"), rs.getLong("deposit_vnd"), rs.getLong("price_vnd"),
                rs.getInt("total"), rs.getInt("available"));
    }

    private static CopyRow copy(ResultSet rs, int n) throws SQLException {
        return new CopyRow(rs.getObject("id", UUID.class), rs.getString("barcode"), rs.getString("tag_id"),
                rs.getString("shelf"), rs.getString("status"), rs.getBoolean("on_loan"));
    }

    private static List<String> strings(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return List.of((String[]) array.getArray());
    }
}
