package shelftap.server.member;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface MemberRepository extends JpaRepository<Member, UUID> {
    @Query("select m from Member m where lower(m.email) = lower(:email)")
    Optional<Member> findByEmail(String email);

    /** Row lock: serialises one member's concurrent checkouts and reservations. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Member m where m.id = :id")
    Optional<Member> lockById(UUID id);

    @Query("select count(m) > 0 from Member m where lower(m.email) = lower(:email)")
    boolean emailTaken(String email);

    /** The member holding a CCCD, by its blind index (unique). */
    Optional<Member> findByCccdIdx(byte[] cccdIdx);

    /** Whether a CCCD is registered, by its blind index ({@link PiiCipher#index}). */
    boolean existsByCccdIdx(byte[] cccdIdx);

    @Query("select count(m) > 0 from Member m where lower(m.email) = lower(:email) and m.id <> :id")
    boolean emailTakenByOther(String email, UUID id);

    /**
     * Whether another member holds this CCCD, by its blind index. A query on {@code cccd} itself cannot work: the converter encrypts the
     * parameter with a fresh IV, so it never equals a stored value.
     */
    boolean existsByCccdIdxAndIdNot(byte[] cccdIdx, UUID id);

    @Query("select m.id from Member m where m.feePaidUntil < :today and m.status = shelftap.server.member.Member$Status.ACTIVE")
    java.util.List<UUID> findIdsWithFeeDue(java.time.LocalDate today);
}
