package shelftap.server.wallet;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface WalletTxRepository extends JpaRepository<WalletTx, UUID> {
    /**
     * Ledger times are whole seconds, so the rows one payment writes share theirs. Newest first, a second reads: refund, fine, annual
     * fee, then the top-up that paid them. An oldest-first reader reverses it.
     */
    String SAME_SECOND = "case kind when 'REFUND_CASH' then 0 when 'CHARGE_REFUND' then 0 when 'FINE_PAYMENT' then 1 when 'ANNUAL_FEE' then 2 else 3 end";

    @Query(value = "select * from wallet_tx where member_id = :memberId order by at desc, " + SAME_SECOND + ", id limit 20",
            nativeQuery = true)
    List<WalletTx> recent(UUID memberId);

    boolean existsByMemberId(UUID memberId);
}
