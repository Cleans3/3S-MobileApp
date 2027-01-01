package shelftap.server.wallet;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface WalletTxRepository extends JpaRepository<WalletTx, UUID> {
    List<WalletTx> findTop20ByMemberIdOrderByAtDescIdDesc(UUID memberId);

    boolean existsByMemberId(UUID memberId);
}
