package shelftap.server.catalog;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.loan.ReservationService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Staff edits the catalog. Titles bump the catalog version through the V8 trigger (updated_at on update) and the row count (insert,
 * delete). Every value is a bind parameter; uniqueness is the database's (a race ends in a unique violation, also a 409).
 */
@Service
public class CatalogAdmin {
    /** `CopyItem` of API.md. */
    public record CopyItem(UUID copyId, UUID titleId, String barcode, String tagId, String shelf, String status, boolean onLoan, boolean held) {
    }

    private static final String COPY_SELECT = """
            select c.id, c.title_id, c.barcode, c.tag_id, c.shelf, c.status,
                   exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null) as on_loan,
                   exists (select 1 from reservation r where r.held_copy_id = c.id and r.status = 'READY') as held
            from copy c\s""";

    private final JdbcClient jdbc;
    private final Catalog catalog;
    private final AuditService audit;
    private final ReservationService reservations;

    CatalogAdmin(JdbcClient jdbc, Catalog catalog, AuditService audit, ReservationService reservations) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.audit = audit;
        this.reservations = reservations;
    }

    @Transactional
    public Catalog.TitleDetail createTitle(String isbn, String title, List<String> authors, List<String> subjects, String coverUrl) {
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("insert into title (id, isbn, title, authors, subjects, cover_url) "
                            + "values (:id, :isbn, :title, cast(:authors as text[]), cast(:subjects as text[]), :cover)")
                    .param("id", id).param("isbn", isbn).param("title", title)
                    .param("authors", authors.toArray(String[]::new)).param("subjects", subjects.toArray(String[]::new))
                    .param("cover", coverUrl, Types.VARCHAR).update();
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.CONFLICT, "isbn: already in the catalog");
        }
        audit.log("TITLE_CREATE", id.toString(), "OK");
        return detail(id);
    }

    @Transactional
    public Catalog.TitleDetail editTitle(UUID titleId, String isbn, String title, List<String> authors, List<String> subjects, String coverUrl) {
        int changed;
        try {
            changed = jdbc.sql("update title set isbn = :isbn, title = :title, authors = cast(:authors as text[]), "
                            + "subjects = cast(:subjects as text[]), cover_url = :cover where id = :id")
                    .param("id", titleId).param("isbn", isbn).param("title", title)
                    .param("authors", authors.toArray(String[]::new)).param("subjects", subjects.toArray(String[]::new))
                    .param("cover", coverUrl, Types.VARCHAR).update();
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.CONFLICT, "isbn: already in the catalog");
        }
        if (changed == 0) {
            throw titleNotFound();
        }
        audit.log("TITLE_EDIT", titleId.toString(), "OK");
        return detail(titleId);
    }

    /** Only a title nobody has ever held: a copy, or a reservation (its row points at the title), keeps it. */
    @Transactional
    public void deleteTitle(UUID titleId) {
        requireTitle(titleId);
        boolean held = jdbc.sql("select exists (select 1 from copy where title_id = :id) or exists (select 1 from reservation where title_id = :id)")
                .param("id", titleId).query(Boolean.class).single();
        if (held) {
            throw new ApiException(ErrorCode.CONFLICT, "title still has copies or reservations");
        }
        try {
            jdbc.sql("delete from title where id = :id").param("id", titleId).update();
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(ErrorCode.CONFLICT, "title still has copies or reservations");
        }
        audit.log("TITLE_DELETE", titleId.toString(), "OK");
    }

    public List<CopyItem> copies(UUID titleId) {
        requireTitle(titleId);
        return jdbc.sql(COPY_SELECT + "where c.title_id = :id order by c.barcode, c.id").param("id", titleId)
                .query((rs, n) -> new CopyItem(rs.getObject("id", UUID.class), rs.getObject("title_id", UUID.class), rs.getString("barcode"),
                        rs.getString("tag_id"), rs.getString("shelf"), rs.getString("status"), rs.getBoolean("on_loan"), rs.getBoolean("held")))
                .list();
    }

    @Transactional
    public CopyItem createCopy(UUID titleId, String barcode, String tagId, String shelf) {
        requireTitle(titleId);
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("insert into copy (id, title_id, barcode, tag_id, shelf, status) values (:id, :title, :barcode, :tag, :shelf, 'LENDABLE')")
                    .param("id", id).param("title", titleId).param("barcode", barcode)
                    .param("tag", tagId, Types.VARCHAR).param("shelf", shelf, Types.VARCHAR).update();
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.CONFLICT, "barcode or tagId: already used by another copy");
        }
        audit.log("COPY_CREATE", id.toString(), "OK");
        reservations.holdFreeCopies(titleId); // a member waiting for the title gets the new copy at once
        return copy(id).orElseThrow();
    }

    /** Row lock first: a checkout locks the same row by tag, so "not while on loan" cannot race a tap. */
    @Transactional
    public CopyItem editCopy(UUID copyId, String barcode, String tagId, String shelf, Copy.Status status) {
        boolean found = jdbc.sql("select id from copy where id = :id for update").param("id", copyId).query(UUID.class).optional().isPresent();
        if (!found) {
            throw new ApiException(ErrorCode.NOT_FOUND, "copy not found");
        }
        boolean onLoan = jdbc.sql("select exists (select 1 from loan where copy_id = :id and returned_at is null)")
                .param("id", copyId).query(Boolean.class).single();
        if (onLoan && status != Copy.Status.LENDABLE) {
            throw new ApiException(ErrorCode.CONFLICT, "status: the copy is on loan");
        }
        try {
            jdbc.sql("update copy set barcode = :barcode, tag_id = :tag, shelf = :shelf, status = :status where id = :id")
                    .param("id", copyId).param("barcode", barcode).param("tag", tagId, Types.VARCHAR)
                    .param("shelf", shelf, Types.VARCHAR).param("status", status.name()).update();
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.CONFLICT, "barcode or tagId: already used by another copy");
        }
        audit.log("COPY_EDIT", copyId.toString(), "OK");
        reservations.copyChanged(copyId); // a withdrawn or lost held copy releases its hold; a copy lendable again is handed out
        return copy(copyId).orElseThrow();
    }

    private Optional<CopyItem> copy(UUID id) {
        return jdbc.sql(COPY_SELECT + "where c.id = :id").param("id", id)
                .query((rs, n) -> new CopyItem(rs.getObject("id", UUID.class), rs.getObject("title_id", UUID.class), rs.getString("barcode"),
                        rs.getString("tag_id"), rs.getString("shelf"), rs.getString("status"), rs.getBoolean("on_loan"), rs.getBoolean("held")))
                .optional();
    }

    private Catalog.TitleDetail detail(UUID id) {
        return catalog.find(id).orElseThrow(CatalogAdmin::titleNotFound);
    }

    private void requireTitle(UUID id) {
        if (!catalog.exists(id)) {
            throw titleNotFound();
        }
    }

    private static ApiException titleNotFound() {
        return new ApiException(ErrorCode.NOT_FOUND, "title not found");
    }
}
