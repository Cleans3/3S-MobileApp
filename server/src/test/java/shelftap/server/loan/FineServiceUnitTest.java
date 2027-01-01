package shelftap.server.loan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.audit.AuditService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for FineService.pay; runs without Docker. */
class FineServiceUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private FineRepository fines;
    private AuditService audit;
    private FineService service;

    @BeforeEach
    void setUp() {
        fines = mock(FineRepository.class);
        audit = mock(AuditService.class);
        service = new FineService(fines, audit, Clock.fixed(NOW, ZoneOffset.UTC), mock(shelftap.server.wallet.WalletService.class));
    }

    @Test
    void paysAnUnpaidFineAndWritesAudit() {
        UUID fineId = UUID.randomUUID();
        Fine fine = new Fine();
        fine.id = fineId;
        fine.amountVnd = 3000;
        when(fines.lockById(fineId)).thenReturn(Optional.of(fine));

        Fine paid = service.pay(fineId);

        assertEquals(NOW, paid.paidAt);
        verify(fines).save(fine);
        verify(audit).log("FINE_PAY", fineId.toString(), "OK");
    }

    @Test
    void rejectsAlreadyPaidFineWithConflict() {
        UUID fineId = UUID.randomUUID();
        Fine fine = new Fine();
        fine.id = fineId;
        fine.paidAt = NOW.minusSeconds(60);
        when(fines.lockById(fineId)).thenReturn(Optional.of(fine));

        ApiException ex = assertThrows(ApiException.class, () -> service.pay(fineId));

        assertEquals(ErrorCode.CONFLICT, ex.code);
        verify(fines, never()).save(fine);
        verify(audit).log("FINE_PAY", fineId.toString(), "ALREADY_PAID");
    }

    @Test
    void rejectsUnknownFineWithNotFound() {
        UUID fineId = UUID.randomUUID();
        when(fines.lockById(fineId)).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> service.pay(fineId));

        assertEquals(ErrorCode.NOT_FOUND, ex.code);
        verify(audit).log("FINE_PAY", fineId.toString(), "NOT_FOUND");
    }
}
