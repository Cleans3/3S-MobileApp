package shelftap.server.loan;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "loan")
public class Loan {
    /** SPEC.md §6.3. PENDING and BORROWED are open ({@code returnedAt == null}); the rest are closed. */
    public enum Status { PENDING, BORROWED, RETURNED, CANCELLED, LOST }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;
    public UUID copyId;
    /** Null once the returned loan has been anonymised. */
    public UUID memberId;
    public Instant outAt;
    public Instant dueAt;
    public Instant returnedAt;
    public int renewals;
    @Enumerated(EnumType.STRING)
    public Status status = Status.BORROWED;
    public long depositVnd;
    /** Set while PENDING: when the request lapses if nobody hands the book over. */
    public Instant expiresAt;
}
