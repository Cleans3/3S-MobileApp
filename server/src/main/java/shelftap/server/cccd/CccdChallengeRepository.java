package shelftap.server.cccd;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.UUID;

public interface CccdChallengeRepository extends JpaRepository<CccdChallenge, UUID> {
    /** Atomic single use: exactly one caller flips `usedAt`, so a nonce can never be redeemed twice. Returns 1 or 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CccdChallenge c set c.usedAt = :now where c.nonce = :nonce and c.usedAt is null and c.expiresAt > :now")
    int consume(String nonce, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CccdChallenge c where c.expiresAt < :cutoff")
    int purgeExpired(Instant cutoff);
}
