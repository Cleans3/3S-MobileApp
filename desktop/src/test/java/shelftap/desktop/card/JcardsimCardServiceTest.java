package shelftap.desktop.card;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The contract against the real applet in jCardSim. */
class JcardsimCardServiceTest extends CardServiceContract {
    @Override
    SimulatedCard newCard() {
        return new JcardsimCardService();
    }

    @Test
    void aReplacedSimulatorRefusesToTalk() {
        card.issue(CARD_ID, PIN, K_ADMIN);
        JcardsimCardService other = new JcardsimCardService();
        other.setPresent(true); // jCardSim 2.2.2 runtime is static: this wipes `card`
        assertThrows(CardException.class, card::status);
        assertEquals(CardStatus.State.BLANK, other.status().state());
    }
}
