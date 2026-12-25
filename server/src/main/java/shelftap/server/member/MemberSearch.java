package shelftap.server.member;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.catalog.Catalog;
import shelftap.server.loan.TicketViews;
import shelftap.server.web.PageDto;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Staff search by any key (`GET /api/members`): the member's own data and cards first, then the books they have out or reserved
 * now. Closed loans never match. The search text is bound, never logged.
 */
@Service
public class MemberSearch {
    /** A title matches from this many characters: fewer would list everyone with any book. */
    private static final int MIN_TITLE = 3;

    private static final String BOOK = """
            (k.number = :number or c.barcode = :q or c.tag_id = :hex or replace(t.isbn, '-', '') = :isbn
             or (:byTitle and shelftap_fold(t.title) like :title escape '\\'))""";

    private static final String HITS = """
            with hit (member_id, matched_by, ticket_id, grp, pri) as (
                select id, 'PROFILE', cast(null as uuid), 0, 0 from member
                 where lower(full_name) like :name escape '!' or lower(email) like :name escape '!'
                    or phone = :q or cccd_idx = :idx or id::text = :lower
                union all
                select member_id, 'CARD', null, 0, 1 from card where card_id = :hex
                union all
                select l.member_id, 'LOAN', k.id, 1, 2
                  from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id left join ticket k on k.loan_id = l.id
                 where l.returned_at is null and l.member_id is not null and %1$s
                union all
                select r.member_id, 'RESERVATION', k.id, 1, 3
                  from reservation r join title t on t.id = r.title_id left join copy c on c.id = r.held_copy_id
                       left join ticket k on k.reservation_id = r.id
                 where r.status in ('WAITING', 'READY') and %1$s
            )
            """.formatted(BOOK);

    private record Hit(UUID memberId, String matchedBy, UUID ticketId) {
    }

    private final MemberRepository members;
    private final JdbcClient jdbc;
    private final PiiCipher pii;
    private final AuditService audit;

    MemberSearch(MemberRepository members, JdbcClient jdbc, PiiCipher pii, AuditService audit) {
        this.members = members;
        this.jdbc = jdbc;
        this.pii = pii;
        this.audit = audit;
    }

    @Transactional
    public PageDto<MemberService.MemberSummary> search(String q, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        params.put("size", size);
        params.put("offset", (long) page * size);
        List<Hit> hits;
        long total;
        if (q.isEmpty()) {
            total = members.count();
            hits = jdbc.sql("select id from member order by full_name, id limit :size offset :offset").params(params)
                    .query((rs, n) -> new Hit(rs.getObject("id", UUID.class), null, null)).list();
        } else {
            String lower = q.toLowerCase(Locale.ROOT);
            String folded = Catalog.fold(q);
            Long number = TicketViews.number(q);
            params.put("q", q);
            params.put("lower", lower);
            params.put("name", "%" + MemberService.escapeLike(lower) + "%");
            params.put("idx", pii.index(q));
            params.put("hex", q.toUpperCase(Locale.ROOT));
            params.put("isbn", q.replace("-", "").toUpperCase(Locale.ROOT));
            params.put("number", number == null ? -1L : number);
            params.put("byTitle", folded.codePointCount(0, folded.length()) >= MIN_TITLE);
            params.put("title", Catalog.likePattern(folded));
            total = jdbc.sql(HITS + "select count(distinct member_id) from hit").params(params).query(Long.class).single();
            hits = jdbc.sql(HITS + """
                            select h.member_id, h.matched_by, h.ticket_id
                            from (select distinct on (member_id) * from hit order by member_id, pri) h join member m on m.id = h.member_id
                            order by h.grp, m.full_name, m.id limit :size offset :offset""")
                    .params(params)
                    .query((rs, n) -> new Hit(rs.getObject("member_id", UUID.class), rs.getString("matched_by"),
                            rs.getObject("ticket_id", UUID.class))).list();
        }
        Map<UUID, Member> byId = members.findAllById(hits.stream().map(Hit::memberId).toList()).stream()
                .collect(Collectors.toMap(m -> m.id, Function.identity()));
        // A book match says who has which book now: a read like the ticket list's.
        if (hits.stream().anyMatch(h -> "LOAN".equals(h.matchedBy()) || "RESERVATION".equals(h.matchedBy()))) {
            audit.log("TICKETS_VIEW", "members", "OK");
        }
        return new PageDto<>(hits.stream()
                .map(h -> MemberService.MemberSummary.of(byId.get(h.memberId()), h.matchedBy(), h.ticketId())).toList(), page, size, total);
    }
}
