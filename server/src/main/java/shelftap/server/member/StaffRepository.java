package shelftap.server.member;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface StaffRepository extends JpaRepository<Staff, UUID> {
    @Query("select s from Staff s where lower(s.username) = lower(:username)")
    Optional<Staff> findByUsername(String username);

    @Query("select count(s) > 0 from Staff s where lower(s.email) = lower(:email)")
    boolean emailTaken(String email);

    /** Row lock: two admin edits of one account run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Staff s where s.id = :id")
    Optional<Staff> lockById(UUID id);
}
