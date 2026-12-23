package shelftap.android.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CameraPermissionTest {
    /** Refused or dismissed dialogs in a row, each given as what Android's rationale flag reads afterwards; true = only Settings is left. */
    private fun settingsAfter(vararg rationale: Boolean): Boolean {
        var outcome = CameraRefusal(refused = false, showSettings = false)
        for (r in rationale) outcome = cameraRefusal(granted = false, rationale = r, refusedBefore = outcome.refused)
        return outcome.showSettings
    }

    @Test fun dismissingTheFirstDialogAsksAgain() = assertFalse(settingsAfter(false, false, false))

    @Test fun oneRefusalAsksAgainEvenAfterADismissal() {
        assertFalse(settingsAfter(true))
        assertFalse(settingsAfter(false, true, true))
    }

    @Test fun aSecondRefusalLeavesOnlySettings() {
        assertTrue(settingsAfter(true, false))
        assertTrue(settingsAfter(true, false, false))
    }

    @Test fun aGrantForgetsTheRefusal() = assertEquals(
        CameraRefusal(refused = false, showSettings = false),
        cameraRefusal(granted = true, rationale = false, refusedBefore = true),
    )
}
