package shelftap.desktop.ui;

import org.junit.jupiter.api.Test;
import shelftap.desktop.card.CardStatus;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnlockLockChoiceTest {
    private static CardStatus card(CardStatus.State state, boolean locked) {
        return new CardStatus(new byte[8], state, state == CardStatus.State.BLOCKED ? 0 : 3, false, false, true,
                false, locked, 0, false);
    }

    @Test
    void aWorkingCardCanOnlyBeLocked() {
        UnlockController.LockChoice c = UnlockController.lockChoice(card(CardStatus.State.ACTIVE, false));
        assertTrue(c.canLock());
        assertFalse(c.canUnlock());
    }

    @Test
    void aLockedCardCanOnlyBeUnlocked() {
        UnlockController.LockChoice c = UnlockController.lockChoice(card(CardStatus.State.ACTIVE, true));
        assertFalse(c.canLock());
        assertTrue(c.canUnlock());
    }

    @Test
    void aCardBlockedByWrongPinsCanOnlyBeUnlocked() {
        UnlockController.LockChoice c = UnlockController.lockChoice(card(CardStatus.State.BLOCKED, false));
        assertFalse(c.canLock());
        assertTrue(c.canUnlock());
    }

    @Test
    void noCardOrABlankCardAllowsNeither() {
        for (UnlockController.LockChoice c : new UnlockController.LockChoice[] {
                UnlockController.lockChoice(null), UnlockController.lockChoice(card(CardStatus.State.BLANK, false))}) {
            assertFalse(c.canLock());
            assertFalse(c.canUnlock());
        }
    }
}
