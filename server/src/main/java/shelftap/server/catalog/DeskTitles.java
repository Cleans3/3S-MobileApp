package shelftap.server.catalog;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.loan.TicketViews;
import shelftap.server.member.MemberService;
import shelftap.server.member.PiiCipher;
import shelftap.server.web.PageDto;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Staff title search by any key (`GET /api/desk/titles`): the book, a copy, a ticket, or a member through their open tickets. */
@Service
public class DeskTitles {
    /** `DeskTitle` of API.md. */
    public record DeskTitle(UUID titleId, String isbn, String title, List<String> authors, List<String> subjects, String coverUrl,
                            int copiesAvailable, int copiesTotal, Integer replacementPriceVnd, String matchedBy, UUID matchedCopyId, UUID matchedTicketId) {
    }

    private static final String HITS = """
            with hit (title_id, matched_by, copy_id, ticket_id, pri) as (
                select id, 'TITLE', cast(null as uuid), cast(null as uuid), 0 from title
                 where shelftap_fold(title) like :text escape '\\' or shelftap_fold(isbn) like :text escape '\\'
                    or shelftap_fold(shelftap_join(authors)) like :text escape '\\' or id::text = :lower or replace(isbn, '-', '') = :isbn
                union all
                select title_id, 'COPY', id, null, 1 from copy where barcode = :q or tag_id = :hex or lower(shelf) = :lower
                union all
                select k.title_id, 'TICKET', coalesce(l.copy_id, r.held_copy_id), k.id, 2
                  from ticket k left join loan l on l.id = k.loan_id left join reservation r on r.id = k.reservation_id
                 where k.number = :number
                union all
                select k.title_id, 'MEMBER', coalesce(l.copy_id, r.held_copy_id), k.id, 3
                  from ticket k left join loan l on l.id = k.loan_id left join reservation r on r.id = k.reservation_id
                       join member m on m.id = coalesce(l.member_id, r.member_id)
                 where (k.loan_id is not null and l.returned_at is null or r.status in ('WAITING', 'READY'))
                   and (lower(m.full_name) like :name escape '!' or m.phone = :q or m.cccd_idx = :idx
                        or exists (select 1 from card d where d.member_id = m.id and d.card_id = :hex))
            ),
            best as (select distinct on (title_id) * from hit order by title_id, pri, ticket_id)
            """;

    private static final String COLUMNS = "select t.id, t.isbn, t.title, t.authors, t.subjects, t.cover_url, t.replacement_price_vnd, " + Catalog.AVAILABLE
            + " as available, (select count(*) from copy c where c.title_id = t.id) as total, ";

    private final JdbcClient jdbc;
    private final PiiCipher pii;
    private final AuditService audit;

    DeskTitles(JdbcClient jdbc, PiiCipher pii, AuditService audit) {
        this.jdbc = jdbc;
        this.pii = pii;
        this.audit = audit;
    }

    @Transactional
    public PageDto<DeskTitle> search(String q, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        params.put("size", size);
        params.put("offset", (long) page * size);
        String select;
        String count;
        if (q.isEmpty()) {
            count = "select count(*) from title";
            select = COLUMNS + "cast(null as text) as matched_by, cast(null as uuid) as copy_id, cast(null as uuid) as ticket_id "
                    + "from title t order by t.title, t.id limit :size offset :offset";
        } else {
            String lower = q.toLowerCase(Locale.ROOT);
            Long number = TicketViews.number(q);
            params.put("q", q);
            params.put("lower", lower);
            params.put("text", Catalog.likePattern(Catalog.fold(q)));
            params.put("name", "%" + MemberService.escapeLike(lower) + "%");
            params.put("idx", pii.index(q));
            params.put("hex", q.toUpperCase(Locale.ROOT));
            params.put("isbn", q.replace("-", "").toUpperCase(Locale.ROOT));
            params.put("number", number == null ? -1L : number);
            count = HITS + "select count(*) from best";
            select = HITS + COLUMNS + "h.matched_by, h.copy_id, h.ticket_id from best h join title t on t.id = h.title_id "
                    + "order by h.pri, t.title, t.id limit :size offset :offset";
        }
        long total = jdbc.sql(count).params(params).query(Long.class).single();
        List<DeskTitle> items = jdbc.sql(select).params(params)
                .query((rs, n) -> new DeskTitle(rs.getObject("id", UUID.class), rs.getString("isbn"), rs.getString("title"),
                        strings(rs.getArray("authors")), strings(rs.getArray("subjects")), rs.getString("cover_url"), rs.getInt("available"),
                        rs.getInt("total"), rs.getObject("replacement_price_vnd", Integer.class), rs.getString("matched_by"), rs.getObject("copy_id", UUID.class),
                        rs.getObject("ticket_id", UUID.class)))
                .list();
        if (items.stream().anyMatch(i -> "MEMBER".equals(i.matchedBy()))) {
            audit.log("TICKETS_VIEW", "titles", "OK");
        }
        return new PageDto<>(items, page, size, total);
    }

    private static List<String> strings(java.sql.Array array) throws SQLException {
        return List.of((String[]) array.getArray());
    }
}
