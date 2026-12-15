package shelftap.server.wallet;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface TopupRepository extends JpaRepository<Topup, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Topup t where t.id = :id")
    Optional<Topup> lockById(UUID id);

    /** What the member's PAID top-ups credited since `since` (the dev confirm route's daily cap). */
    @Query("select coalesce(sum(t.amountVnd), 0) from Topup t where t.memberId = :memberId and t.status = :status and t.paidAt >= :since")
    long sumSince(UUID memberId, Topup.Status status, java.time.Instant since);

    default long paidSince(UUID memberId, java.time.Instant since) {
        return sumSince(memberId, Topup.Status.PAID, since);
    }
}
