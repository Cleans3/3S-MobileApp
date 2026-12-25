package shelftap.server.audit;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    boolean existsByActorIdAndActionAndTargetAndOutcomeAndAtAfter(String actorId, String action, String target, String outcome, java.time.Instant after);
}
