package shelftap.server.catalog;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface CopyRepository extends JpaRepository<Copy, UUID> {
    /** Row lock: two taps on the same tag run one after the other, so only the first can win. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Copy c where c.tagId = :tagId")
    Optional<Copy> lockByTagId(String tagId);

    /** The same row lock by id, for the desk, which also lends copies without a tag. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Copy c where c.id = :id")
    Optional<Copy> lockById(java.util.UUID id);

    /** The same row lock by barcode, for barcode-based desk returns. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Copy c where c.barcode = :barcode")
    Optional<Copy> lockByBarcode(String barcode);

    Optional<Copy> findByTagId(String tagId);
}
