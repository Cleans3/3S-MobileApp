package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import shelftap.server.catalog.Catalog;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.MemberService;
import shelftap.server.member.PiiCipher;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The read side of tickets (`Ticket` of API.md). The status is derived from the reservation or loan the ticket belongs to. A closed
 * ticket never names its member: staff see no reading history, and only its exact code finds it.
 */
@Component
public class TicketViews {
    public enum Filter { OPEN, WAITING, READY, BORROWED, OVERDUE, REPORTED }

    /** The amounts a resolve suggests for this book. */
    public record Charges(long lostVnd, long majorVnd, long minorVnd) {
    }

    public record Ticket(UUID ticketId, String code, String status, String source, Instant createdAt, UUID memberId, String memberName,
                         UUID titleId, String title, String coverUrl, UUID copyId, String barcode, String shelf, UUID reservationId,
                         UUID loanId, boolean fromShelf, Instant holdUntil, Instant outAt, Instant dueAt, Instant returnedAt,
                         int renewals, int overdueDays, int fineDueVnd, LossStore.Report report, Charges charges) {
    }

    private static final Pattern CODE = Pattern.compile("(?i)PM-?(\\d{1,18})");
    private static final String OPEN = "v.status in ('WAITING', 'READY', 'BORROWED')";

    // ponytail: the derived status cannot be indexed, so a list reads every ticket; store an open flag if the table grows large.
    private static final String FROM = """
             from (select k.id, k.number, k.source, k.created_at, k.title_id, t.title, t.isbn, t.cover_url, k.reservation_id, k.loan_id,
                          case when k.loan_id is null then r.status when l.returned_at is null then 'BORROWED' when l.lost then 'LOST'
                               else 'RETURNED' end as status,
                          t.replacement_price_vnd, p.kind as report_kind, p.source as report_source, p.reported_at,
                          coalesce(r.from_shelf, false) as from_shelf, r.ready_at, coalesce(l.member_id, r.member_id) as member_id,
                          c.id as copy_id, c.barcode, c.tag_id, c.shelf, l.out_at, l.due_at, l.returned_at, coalesce(l.renewals, 0) as renewals
                     from ticket k join title t on t.id = k.title_id
                     left join reservation r on r.id = k.reservation_id
                     left join loan l on l.id = k.loan_id
                     left join loan_report p on p.loan_id = l.id and p.status = 'OPEN'
                     left join copy c on c.id = coalesce(l.copy_id, r.held_copy_id)) v
             left join member m on m.id = v.member_id
            """;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final PiiCipher pii;
    private final ShelfTapProperties.Loan policy;

    TicketViews(JdbcClient jdbc, Clock clock, PiiCipher pii, ShelfTapProperties props) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.pii = pii;
        this.policy = props.loan();
    }

    /** The number in a ticket code ({@code PM-000123}, {@code pm123}), or null. */
    public static Long number(String q) {
        Matcher code = CODE.matcher(q);
        return code.matches() ? Long.parseLong(code.group(1)) : null;
    }

    PageDto<Ticket> search(String q, Filter filter, UUID memberId, UUID titleId, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = switch (filter) {
            case OPEN -> OPEN;
            case WAITING, READY, BORROWED -> "v.status = '" + filter.name() + "'";
            case OVERDUE -> "v.status = 'BORROWED' and v.due_at < :now";
            case REPORTED -> "v.status = 'BORROWED' and v.report_kind is not null";
        };
        if (filter == Filter.OVERDUE) {
            params.put("now", LoanViews.odt(clock.instant()));
        }
        Long number = number(q);
        if (number != null) {
            // The exact code also finds a closed ticket, but never through a member filter: that would say whose it was.
            if (filter == Filter.OPEN && memberId == null) {
                where = "(" + where + " or not " + OPEN + ")";
            }
            where += " and v.number = :number";
            params.put("number", number);
        } else if (!q.isEmpty()) {
            where += " and (v.member_id::text = :lower or lower(m.full_name) like :name escape '!' or m.phone = :q or m.cccd_idx = :idx"
                    + " or exists (select 1 from card d where d.member_id = v.member_id and d.card_id = :hex)"
                    + " or shelftap_fold(v.title) like :title escape '\\' or replace(v.isbn, '-', '') = :isbn or v.barcode = :q or v.tag_id = :hex)";
            String lower = q.toLowerCase(Locale.ROOT);
            params.put("q", q);
            params.put("lower", lower);
            params.put("name", "%" + MemberService.escapeLike(lower) + "%");
            params.put("idx", pii.index(q));
            params.put("hex", q.toUpperCase(Locale.ROOT));
            params.put("isbn", q.replace("-", "").toUpperCase(Locale.ROOT));
            params.put("title", Catalog.likePattern(Catalog.fold(q)));
        }
        if (memberId != null) {
            where += " and v.member_id = :member and " + OPEN;
            params.put("member", memberId);
        }
        if (titleId != null) {
            where += " and v.title_id = :titleId";
            params.put("titleId", titleId);
        }
        long total = jdbc.sql("select count(*)" + FROM + " where " + where).params(params).query(Long.class).single();
        String order = switch (filter) {
            case READY -> "v.ready_at + make_interval(secs => case when v.from_shelf then :shelfHold else :hold end), v.number";
            case OVERDUE -> "v.due_at, v.number";
            case REPORTED -> "v.reported_at, v.number";
            default -> "v.number desc";
        };
        if (filter == Filter.READY) {
            params.put("shelfHold", (double) policy.shelfHold().toSeconds());
            params.put("hold", (double) policy.reservationHold().toSeconds());
        }
        params.put("size", size);
        params.put("offset", (long) page * size);
        List<Ticket> items = jdbc.sql("select v.*, m.full_name" + FROM + " where " + where + " order by " + order + " limit :size offset :offset")
                .params(params).query(this::row).list();
        return new PageDto<>(items, page, size, total);
    }

    Ticket get(UUID ticketId) {
        return one("v.id = :id", ticketId);
    }

    Ticket ofLoan(UUID loanId) {
        return one("v.loan_id = :id", loanId);
    }

    private Ticket one(String where, UUID id) {
        return jdbc.sql("select v.*, m.full_name" + FROM + " where " + where).param("id", id).query(this::row).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "ticket not found"));
    }

    private Ticket row(ResultSet rs, int n) throws SQLException {
        String status = rs.getString("status");
        boolean open = status.equals("WAITING") || status.equals("READY") || status.equals("BORROWED");
        boolean fromShelf = rs.getBoolean("from_shelf");
        Instant readyAt = instant(rs, "ready_at");
        Instant dueAt = instant(rs, "due_at");
        int late = status.equals("BORROWED") ? Math.toIntExact(LoanService.overdueDays(dueAt, clock.instant())) : 0;
        boolean borrowed = status.equals("BORROWED");
        Charges charges = null;
        if (borrowed) {
            long price = policy.replacementVnd(rs.getObject("replacement_price_vnd", Integer.class));
            charges = new Charges(price, price, policy.minorDamageVnd(price));
        }
        return new Ticket(rs.getObject("id", UUID.class), TicketStore.code(rs.getLong("number")), status, rs.getString("source"),
                instant(rs, "created_at"), open ? rs.getObject("member_id", UUID.class) : null, open ? rs.getString("full_name") : null,
                rs.getObject("title_id", UUID.class), rs.getString("title"), rs.getString("cover_url"), rs.getObject("copy_id", UUID.class),
                rs.getString("barcode"), rs.getString("shelf"), rs.getObject("reservation_id", UUID.class), rs.getObject("loan_id", UUID.class),
                fromShelf, status.equals("READY") ? readyAt.plus(fromShelf ? policy.shelfHold() : policy.reservationHold()) : null,
                instant(rs, "out_at"), dueAt, instant(rs, "returned_at"), rs.getInt("renewals"), late, late * policy.finePerDayVnd(),
                borrowed ? LoanViews.report(rs) : null, charges);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
