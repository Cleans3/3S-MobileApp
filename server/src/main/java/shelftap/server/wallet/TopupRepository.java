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
}
