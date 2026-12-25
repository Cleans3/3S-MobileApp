package shelftap.server.loan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/** The writes of the `ticket` table: who creates one and how it follows a reservation into its loan. */
@Component
public class TicketStore {
    private final JdbcClient jdbc;

    TicketStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code PM-000123}. */
    static String code(long number) {
        return "PM-%06d".formatted(number);
    }

    /** Exactly one of {@code reservationId} and {@code loanId}; that row must be flushed to the database already. */
    void open(String source, UUID titleId, UUID reservationId, UUID loanId, Instant at) {
        jdbc.sql("insert into ticket (source, title_id, reservation_id, loan_id, created_at) values (:source, :title, "
                        + "cast(:reservation as uuid), cast(:loan as uuid), :at)")
                .param("source", source).param("title", titleId)
                .param("reservation", reservationId == null ? null : reservationId.toString(), java.sql.Types.VARCHAR)
                .param("loan", loanId == null ? null : loanId.toString(), java.sql.Types.VARCHAR)
                .param("at", LoanViews.odt(at)).update();
    }

    /** The reservation was served: its ticket now carries the loan. False if the reservation had none. */
    boolean serve(UUID reservationId, UUID loanId) {
        return jdbc.sql("update ticket set loan_id = :loan, reservation_id = null where reservation_id = :reservation")
                .param("loan", loanId).param("reservation", reservationId).update() > 0;
    }

    /**
     * The loan is losing its member: a ticket made by a reservation keeps the reservation's time, which would still point at it
     * (and so at the member). The loan's own time replaces it.
     */
    void forgetReservationTime(UUID loanId) {
        jdbc.sql("update ticket set created_at = loan.out_at from loan where loan.id = ticket.loan_id and ticket.loan_id = :loan")
                .param("loan", loanId).update();
    }

    /** Dev demo data writes loans and reservations as rows, so their tickets are made afterwards (V21 did this once for real ones). */
    public void openMissing() {
        jdbc.sql("""
                insert into ticket (source, title_id, reservation_id, loan_id, created_at)
                select source, title_id, reservation_id, loan_id, created_at
                from (select 'RESERVATION' as source, r.title_id, r.id as reservation_id, null::uuid as loan_id, r.placed_at as created_at
                        from reservation r
                       where r.status in ('WAITING', 'READY') and not exists (select 1 from ticket k where k.reservation_id = r.id)
                      union all
                      select 'DESK', c.title_id, null, l.id, l.out_at from loan l join copy c on c.id = l.copy_id
                       where l.returned_at is null and not exists (select 1 from ticket k where k.loan_id = l.id)) open_rows
                order by created_at""").update();
    }
}
