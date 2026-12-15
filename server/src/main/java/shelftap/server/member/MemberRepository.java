package shelftap.server.member;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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

    boolean existsByCccd(String cccd);

    @Query("select count(m) > 0 from Member m where lower(m.email) = lower(:email) and m.id <> :id")
    boolean emailTakenByOther(String email, UUID id);

    boolean existsByCccdAndIdNot(String cccd, UUID id);

    /**
     * Staff search. {@code p} is a lower-cased {@code %q%} with LIKE wildcards escaped by {@code !}; the CCCD and the phone
     * only match whole, so a partial national ID or phone number cannot be probed. Empty {@code q} matches all.
     */
    @Query("select m from Member m where :q = '' or lower(m.fullName) like :p escape '!' or lower(m.email) like :p escape '!'"
            + " or m.phone = :q or m.cccd = :q")
    Page<Member> search(String q, String p, Pageable pageable);

    @Query("select m.id from Member m where m.feePaidUntil < :today and m.status = shelftap.server.member.Member$Status.ACTIVE")
    java.util.List<UUID> findIdsWithFeeDue(java.time.LocalDate today);
}
