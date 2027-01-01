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

/** Append-only ledger row for every wallet balance change. */
@Entity
@Table(name = "wallet_tx")
public class WalletTx {
    public enum Kind { TOPUP_QR, TOPUP_CASH, ANNUAL_FEE, FINE_PAYMENT, DEPOSIT_HOLD, DEPOSIT_REFUND }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;
    public UUID memberId;
    /** Positive for credits, negative for debits. */
    public long amountVnd;
    @Enumerated(EnumType.STRING)
    public Kind kind;
    public UUID refId;
    public long balanceAfter;
    public Instant at;
}
