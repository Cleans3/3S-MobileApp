package shelftap.server.loan;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FineRepository extends JpaRepository<Fine, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from Fine f where f.id = :id")
    Optional<Fine> lockById(UUID id);

    boolean existsByMemberIdAndPaidAtIsNull(UUID memberId);

    List<Fine> findByMemberIdOrderByAssessedAtDesc(UUID memberId);

    Optional<Fine> findByLoanIdAndKind(UUID loanId, Fine.Kind kind);
}
