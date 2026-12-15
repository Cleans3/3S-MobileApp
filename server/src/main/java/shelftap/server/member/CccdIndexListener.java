package shelftap.server.member;

import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import org.springframework.stereotype.Component;

/** Keeps {@link Member#cccdIdx}, the blind index, in step with {@link Member#cccd} whenever a member is saved. */
@Component
public class CccdIndexListener {
    private final PiiCipher pii;

    public CccdIndexListener(PiiCipher pii) {
        this.pii = pii;
    }

    @PrePersist
    @PreUpdate
    void index(Member m) {
        m.cccdIdx = m.cccd == null ? null : pii.index(m.cccd);
    }
}
