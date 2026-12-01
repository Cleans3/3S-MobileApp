package shelftap.server.wallet;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Simulated QR top-up request. */
@Entity
@Table(name = "topup")
public class Topup {
    public enum Status { PENDING, PAID, EXPIRED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;
    public UUID memberId;
    public long amountVnd;
    @Enumerated(EnumType.STRING)
    public Status status;
    public Instant createdAt;
    public Instant expiresAt;
    public Instant paidAt;
}
