package shelftap.server.loan;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReservationRepository extends JpaRepository<Reservation, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> lockById(UUID id);

    /** A queued reservation of the member for the title, waiting or held (a shelf hold is not one: see countOpenShelfHolds). */
    @Query("select count(r) > 0 from Reservation r where r.titleId = :titleId and r.memberId = :memberId and r.fromShelf = false "
            + "and r.status in (shelftap.server.loan.Reservation.Status.WAITING, shelftap.server.loan.Reservation.Status.READY)")
    boolean hasOpenQueued(UUID titleId, UUID memberId);

    /** The member's shelf holds not yet picked up. */
    @Query("select count(r) from Reservation r where r.memberId = :memberId and r.fromShelf = true "
            + "and r.status = shelftap.server.loan.Reservation.Status.READY")
    long countOpenShelfHolds(UUID memberId);

    /** Any open reservation of the member for the title, queued or a shelf hold: a member has one per title. */
    @Query("select count(r) > 0 from Reservation r where r.titleId = :titleId and r.memberId = :memberId "
            + "and r.status in (shelftap.server.loan.Reservation.Status.WAITING, shelftap.server.loan.Reservation.Status.READY)")
    boolean hasOpen(UUID titleId, UUID memberId);

    /**
     * Anyone other than `memberId` waiting for, or holding a returned copy of, the title: then a loan of it is not renewed. A shelf
     * hold does not count: its copy was on the shelf, nobody waits for the copy on loan.
     */
    @Query("select count(r) > 0 from Reservation r where r.titleId = :titleId and r.memberId <> :memberId and r.fromShelf = false "
            + "and r.status in (shelftap.server.loan.Reservation.Status.WAITING, shelftap.server.loan.Reservation.Status.READY)")
    boolean othersOpen(UUID titleId, UUID memberId);

    /*
     * The three lookups below are followed by a write of the same row (promote, fulfil), and Reservation has no version, so they
     * lock it: a return that promotes the next waiter and a member borrowing another copy of the title would otherwise overwrite
     * each other's write (lost update). After waiting for the lock the database re-checks the status, so the second one sees the
     * change of the first. Lock order: loan or member, then copy, then reservation; nothing locks a reservation and then asks for
     * a member, a copy or a loan.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Reservation> findFirstByTitleIdAndStatusOrderBySeqAsc(UUID titleId, Reservation.Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Reservation> findByHeldCopyIdAndStatus(UUID heldCopyId, Reservation.Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Reservation> findFirstByTitleIdAndMemberIdAndStatus(UUID titleId, UUID memberId, Reservation.Status status);

    List<Reservation> findByStatusAndFromShelfAndReadyAtBefore(Reservation.Status status, boolean fromShelf, Instant cutoff);
}
