package shelftap.server.cccd;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "cccd_challenge")
public class CccdChallenge {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;
    /** Base64 of the 8 random bytes. Not secret: the chip's signature over it is the proof. */
    public String nonce;
    public Instant expiresAt;
    public Instant usedAt;
}
