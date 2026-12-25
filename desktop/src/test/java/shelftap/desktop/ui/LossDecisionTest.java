package shelftap.desktop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import shelftap.desktop.api.Ticket;

class LossDecisionTest {
    private static final Ticket.Charges CHARGES = new Ticket.Charges(150_000, 150_000, 45_000);

    private static Ticket.Report report(String kind) {
        return new Ticket.Report(kind, "MEMBER", null);
    }

    @Test
    void theReportPreselectsAndOnlyAReportCanBeDismissed() {
        assertEquals("LOST", LossDecision.preselected(report("LOST")));
        assertEquals("DAMAGED_MINOR", LossDecision.preselected(report("DAMAGED")));
        assertNull(LossDecision.preselected(null));
        assertEquals(3, LossDecision.outcomes(null).size());
        assertEquals("DISMISS", LossDecision.outcomes(report("LOST")).get(3));
    }

    @Test
    void theChargeIsSentOnlyWhenEdited() {
        assertNull(LossDecision.choice("DAMAGED_MINOR", "45000", CHARGES).chargeVnd());
        assertNull(LossDecision.choice("DAMAGED_MINOR", "45.000", CHARGES).chargeVnd());
        assertNull(LossDecision.choice("LOST", "", CHARGES).chargeVnd());
        assertNull(LossDecision.choice("DISMISS", "1000", CHARGES).chargeVnd());
        assertEquals(0L, LossDecision.choice("LOST", "0", CHARGES).chargeVnd());
        assertEquals(20_000L, LossDecision.choice("LOST", "20000", CHARGES).chargeVnd());
        assertEquals(1, LossDecision.problems(null, "").size());
        assertEquals(1, LossDecision.problems("LOST", "abc").size());
        assertEquals(1, LossDecision.problems("LOST", "10000001").size());
    }
}
