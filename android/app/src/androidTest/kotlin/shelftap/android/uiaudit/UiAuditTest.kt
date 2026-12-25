package shelftap.android.uiaudit

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.view.View
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.performScrollToIndex
import shelftap.android.api.Bill
import shelftap.android.api.BillKind
import shelftap.android.api.Bills
import shelftap.android.api.Fine
import shelftap.android.api.FineKind
import shelftap.android.api.LoanReport
import shelftap.android.api.ReportKind
import shelftap.android.api.ReportSource
import shelftap.android.ui.formatVnd
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import shelftap.android.ui.StartupScreen
import shelftap.android.ui.CardLoginContent
import shelftap.android.ui.ChangePasswordContent
import shelftap.android.ui.PasswordUi
import shelftap.android.ui.theme.AdaptiveSize
import shelftap.android.ui.SignInSplitFrame
import shelftap.android.ui.theme.Spacing
import androidx.compose.foundation.layout.BoxWithConstraints
import shelftap.android.ui.LockContent
import shelftap.android.ui.OfflineContent
import shelftap.android.ui.CheckoutViewModel
import shelftap.android.ui.DoneCard
import shelftap.android.ui.FailedCard
import shelftap.android.ui.NfcStage
import shelftap.android.ui.SendingCard
import shelftap.android.ui.StepUpCard
import shelftap.android.ui.theme.EffectTier
import shelftap.android.ui.theme.LocalEffectTier
import shelftap.android.ui.theme.ShelfTapTheme
import shelftap.android.ui.uiText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckPreset
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityHierarchyCheckResult
import com.google.android.apps.common.testing.accessibility.framework.Parameters
import com.google.android.apps.common.testing.accessibility.framework.uielement.AccessibilityHierarchyAndroid
import com.google.android.apps.common.testing.accessibility.framework.utils.contrast.BitmapImage
import java.io.File
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import shelftap.android.AppContainer
import shelftap.android.MainActivity
import shelftap.android.R
import shelftap.android.session.LogoutReason
import shelftap.android.ShelfTapApp
import shelftap.android.data.Repository
import shelftap.android.session.SessionManager

/**
 * UI audit for optimization/ui-ux-plan.md §8.2: the real app (MainActivity, its theme and navigation) on a device,
 * fed by [AuditData] instead of a server. On each main screen it runs the Accessibility Test Framework checks (the
 * engine behind Accessibility Scanner) on the live accessibility tree plus a rendered screenshot, and saves both.
 *
 * Measurement only: skipped unless the instrumentation argument `uiAudit` (a label such as `A`) is set. Run it through
 * `optimization/ui-ux/audit/run_audit.ps1`, which sets the device configuration (dark mode, font scale, width) for each
 * `config` and pulls the results from `<externalFilesDir>/ui-audit/<label>/` to the host.
 *
 * The container's session, vault and repository are swapped by reflection, so the code under audit is the unchanged
 * product code. FLAG_SECURE stays set by MainActivity; screenshots are drawn from the view tree in-process
 * (`View.draw`), which FLAG_SECURE does not affect, and are never taken through the system.
 */
@RunWith(AndroidJUnit4::class)
class UiAuditTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val label = args.getString("uiAudit").orEmpty()
    private val config = args.getString("config") ?: "light"
    private val uiAutomation by lazy {
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).apply {
            serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS }
        }
    }
    private val outDir by lazy { File(instrumentation.targetContext.getExternalFilesDir(null), "ui-audit/$label").apply { mkdirs() } }

    @Before
    fun gate() = assumeTrue("pass -Pandroid.testInstrumentationRunnerArguments.uiAudit=<label> to run the UI audit", label.isNotEmpty())

    /**
     * The effects of the app at real speed, for a screen recording (`optimization/ui-ux/tools/record_effects.ps1` runs this and pulls the video).
     * Measurement only: skipped unless the instrumentation argument `uiVideo` is set. The app sets FLAG_SECURE, which also blacks out
     * `screenrecord`; this test clears the flag on the window of its own run (the product code is not changed and no build ships without
     * the flag). It goes through the same sequence twice: the first pass warms up the code (an unoptimised debug build is slow the first
     * time through), and only the second is recorded, started and stopped by the test itself with the system's `screenrecord`.
     */
    @Test
    fun effectsVideo() {
        assumeTrue("pass -e uiVideo 1 (and uiAudit <label>) to record the effects", args.getString("uiVideo") != null && label.isNotEmpty())
        val app = instrumentation.targetContext.applicationContext as ShelfTapApp
        val session = installFakes(app.container)
        runBlocking { app.container.themeStore.setForcedEffect(args.getString("tier")) }
        runBlocking { session.restore() }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
            waitFor(str(R.string.welcome_guest))
            runBlocking { session.login(AuditData.EMAIL, "audit-only") }
            waitFor(str(R.string.catalog_theme))
            runCatching { waitFor(str(R.string.recommend_strip_note)) }
            effectsPass(scenario)  // warm-up, not recorded
            val remote = "/data/local/tmp/effects-$label.mp4"
            uiAutomation.executeShellCommand("screenrecord --bit-rate 3000000 --size ${args.getString("videoSize") ?: "576x1248"} --time-limit 170 $remote")
            Thread.sleep(2500) // the encoder starts
            // The frame statistics of the recorded pass only (the system counts frames per process): reset now, read after it.
            uiAutomation.executeShellCommand("dumpsys gfxinfo ${instrumentation.targetContext.packageName} reset").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
            effectsPass(scenario)
            Thread.sleep(800)
            File(outDir, "gfxinfo.txt").writeBytes(uiAutomation.executeShellCommand("dumpsys gfxinfo ${instrumentation.targetContext.packageName}").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() })
            uiAutomation.executeShellCommand("pkill -INT screenrecord").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
            Thread.sleep(3000) // the file is finished
        }
    }

    private fun pause(ms: Long) = Thread.sleep(ms)

    /** What a person would do to see the effects: scroll, open and close the menu, open a book and go back, switch screens. */
    private fun effectsPass(scenario: ActivityScenario<MainActivity>) {
        pause(1200)
        compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }; pause(1000)
        compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeDown() }; pause(1000)
        // A window wide enough for a rail or a fixed menu has no ☰ button: nothing to open there.
        if (hasBurger()) {
            openMenu(); pause(1300)
            compose.onAllNodesWithContentDescription(str(R.string.menu_close))[0].performClick(); pause(1100)
        }
        // The ISBN tile can lie below the fold of a very short window (the cover screen of a flip phone): then the book is only waited for by its page settling.
        openFirstTitle(); runCatching { waitFor(AuditData.titles.first().isbn) }; compose.waitForIdle(); pause(2200)
        // On a wide window the book is a pane beside the list, closed by its own button; elsewhere it is a screen to go back from.
        val closePane = compose.onAllNodesWithContentDescription(str(R.string.title_close_pane))
        if (closePane.fetchSemanticsNodes().isNotEmpty()) closePane[0].performClick() else scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        // The home comes back scrolled to where it was: on a short window its banner may be off screen (a lazy list does not compose it), so do not wait for it.
        runCatching { waitFor(str(R.string.catalog_theme)) }; compose.waitForIdle(); pause(1400)
        tab(R.string.tab_loans); waitFor(AuditData.loans.first().title); pause(1600)
        tab(R.string.tab_reservations); waitFor(AuditData.reservations.first().title); pause(1600)
        tab(R.string.tab_catalog); runCatching { waitFor(str(R.string.catalog_theme)) }; compose.waitForIdle(); pause(1400)
    }

    @Test
    fun tour() {
        val app = instrumentation.targetContext.applicationContext as ShelfTapApp
        val session = installFakes(app.container)
        // The effect tier the run is made at (FULL, MEDIUM or LIGHT); the phone's own choice when none is given. Always set, because the setting is kept between runs.
        runBlocking { app.container.themeStore.setForcedEffect(args.getString("tier")) }
        runBlocking { session.restore() } // empty vault -> LoggedOut

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }

            // Logged out with no reason: the welcome screen first, then the catalog as a guest, and the login one step away in the menu.
            waitFor(str(R.string.welcome_guest))
            audit("welcome", activity)
            compose.onNodeWithText(str(R.string.welcome_guest)).performClick()
            waitFor(str(R.string.catalog_theme)) // the banner: always on screen, unlike the strips below it at a large font
            audit("guest", activity)
            openMenu(); loginEntry()
            waitFor(str(R.string.login_split_card))
            audit("login", activity)

            runBlocking { session.login(AuditData.EMAIL, "audit-only") }
            waitFor(str(R.string.catalog_theme)) // the banner: always on screen, unlike the strips below it at a large font
            // The "Suggestions for you" strip is worked out after the home is drawn and pushes the strips below it down: wait for it, or a tap
            // aimed at a button lands on whatever moved under it. (With a very large font it is below the screen and is not waited for.)
            runCatching { waitFor(str(R.string.recommend_strip_note)) }
            audit("catalog", activity)
            // Mid-scroll: the page passes under the top bar and the floating button.
            compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }
            compose.waitForIdle()
            captureHardware(activity.window.decorView)?.let { bmp -> File(outDir, "$config/catalog-scrolled-hw.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeDown() }
            compose.waitForIdle()
            holdShot("press-burger", compose.onAllNodesWithContentDescription(str(R.string.menu_open)), activity)
            holdShot("press-card", compose.onAllNodes(hasContentDescription(AuditData.titles.first().title, substring = true)), activity, scroll = true)

            // "See all books" opens the list: the search field and the row of subject chips on glass over the rows.
            // The button is the last item of a lazy column, so it exists only once scrolled to: scroll the list to that item.
            compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(str(R.string.catalog_see_all_books)))
            // Clicked through its semantics: at the end of the page the button can sit partly under the floating button, and a tap at its
            // centre would land on that.
            compose.onNodeWithText(str(R.string.catalog_see_all_books)).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
            waitFor(str(R.string.catalog_chip_all))
            audit("list", activity)
            // A chip searches its subject (the second chip is the first subject).
            compose.onAllNodes(hasText(str(R.string.catalog_chip_all)).not() and isSelectable()).onFirst().performClick()
            compose.waitForIdle()
            audit("list-subject", activity)
            // The back button of the bar (the menu button turned into ←) closes the list and returns to the catalog's home.
            // (A wide window has no top bar with a back button: there the back gesture does it.)
            if (hasBurger() || compose.onAllNodesWithContentDescription(str(R.string.back_to_catalog)).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithContentDescription(str(R.string.back_to_catalog)).performClick()
            } else {
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            }
            waitFor(str(R.string.catalog_theme))

            if (config == "ref") {
                // The reference size also records the opening of the book page frame by frame (screen slide, the floating button turning into the bar).
                compose.mainClock.autoAdvance = false
                openFirstTitle()
                recordFrames(activity, "detail-open", listOf(20, 20, 20, 20, 30, 30, 40, 40, 60))
                compose.mainClock.autoAdvance = true
                compose.waitForIdle()
            } else {
                openFirstTitle()
            }
            waitFor(AuditData.titles.first().isbn) // the ISBN tile of the book page
            audit("detail", activity)
            // On a wide window the detail is a pane beside the list, not a screen to go back from.
            if (config == "expanded") {
                // The wide menu folds into the rail and opens again; the book's pane closes and gives its room back to the list.
                compose.onNodeWithContentDescription(str(R.string.nav_collapse)).performClick(); compose.waitForIdle()
                audit("nav-folded", activity)
                compose.onNodeWithContentDescription(str(R.string.nav_expand)).performClick(); compose.waitForIdle()
                compose.onNodeWithContentDescription(str(R.string.title_close_pane)).performClick(); compose.waitForIdle()
                audit("pane-closed", activity)
            } else if (config == "ref") {
                compose.mainClock.autoAdvance = false
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                recordFrames(activity, "detail-close", listOf(20, 20, 20, 20, 30, 30, 40, 40, 60))
                compose.mainClock.autoAdvance = true
                compose.waitForIdle()
            } else {
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            }

            // "Suggestions for you": worked out on the phone from the fake loans, reservations and history; the fixtures give it something to suggest.
            tab(R.string.tab_recommend_menu); waitFor(str(R.string.recommend_note))
            audit("recommend", activity)

            tab(R.string.tab_loans); waitFor(AuditData.loans.first().title)
            audit("loans", activity)

            // The emulator has no NFC, so Checkout shows its "This phone has no NFC." state; a phone with NFC shows "Self-checkout".
            compose.onNode(hasText(str(R.string.checkout_pill)) or hasContentDescription(str(R.string.tab_checkout))).performClick()
            // A phone with NFC (or with NFC switched off) shows other words than the emulator's: wait for any of them, and go on when none comes (the shot is taken anyway).
            runCatching { waitFor(str(R.string.checkout_title), str(R.string.nfc_missing)) }
            compose.waitForIdle()
            audit("checkout", activity)
            // The emulator has no NFC, so the states of the self-checkout are drawn on their own, over the app.
            overlayShot("checkout-wait", activity) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    NfcStage()
                    Text(str(R.string.checkout_hold), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                }
            }
            overlayShot("history-stepup", activity) { StepUpCard(onLogin = {}) }
            overlayShot("password-first", activity, pad = 0.dp) {
                // as the app draws it: beside the shelves in a wide window
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val split = maxWidth >= AdaptiveSize.signInSplitMin
                    val content: @Composable () -> Unit = { ChangePasswordContent(forced = true, ui = PasswordUi(), onSendCode = {}, onSave = { _, _, _ -> }, onLogout = {}, split = split) }
                    if (split) SignInSplitFrame(content) else content()
                }
            }
            overlayShot("lock", activity) { LockContent(onUnlock = {}, onLogout = {}) }
            overlayShot("offline", activity) { OfflineContent(busy = false, tries = 2, onRetry = {}, onLogout = {}, onBrowse = {}) }
            // The entrance of the start screen, frame by frame (the composition clock is advanced by hand): 120 ms, 300 ms, then done.
            overlayShot("splash-120ms", activity, pad = 0.dp, advanceMs = 120) { StartupScreen() }
            overlayShot("splash-300ms", activity, pad = 0.dp, advanceMs = 300) { StartupScreen() }
            overlayShot("splash-600ms", activity, pad = 0.dp, advanceMs = 600) { StartupScreen() }
            overlayShot("splash-1000ms", activity, pad = 0.dp, advanceMs = 1000) { StartupScreen() }
            overlayShot("splash", activity, pad = 0.dp) { StartupScreen() }
            overlayShot("login-card", activity) { CardLoginContent(busy = false, error = null, onBack = {}) }
            overlayShot("login-card-busy", activity) { CardLoginContent(busy = true, error = null, onBack = {}) }
            overlayShot("checkout-sending", activity) { SendingCard() }
            overlayShot("checkout-done", activity) { DoneCard(AuditData.loans[1], onAgain = {}, onLoans = {}) }
            overlayShot("checkout-failed", activity) { FailedCard(CheckoutViewModel.UiState.Failed(uiText(R.string.err_unpaid_fine), unpaidFine = true), onAgain = {}, onLoans = {}) }

            tab(R.string.tab_reservations); waitFor(AuditData.reservations.first().title)
            audit("reservations", activity)
            // Cancelling asks first, inside the card.
            compose.onNodeWithContentDescription(str(R.string.reservations_cancel_for, AuditData.reservations.first().title)).performClick()
            waitFor(str(R.string.reservations_cancel_ask, AuditData.reservations.first().title))
            audit("reservations-asking", activity)
            compose.onNodeWithText(str(R.string.reservations_keep)).performClick()
            compose.waitForIdle()

            tab(R.string.tab_account); waitFor(AuditData.me.fullName)
            audit("account", activity)
            // The notifications group: its switches, and the explanation that comes before Android's own question (on a wide window the group is a section: open it first).
            openAccountSection(R.string.account_notifications)
            compose.waitForIdle()
            compose.onNode(hasScrollAction() and hasAnyDescendant(hasText(str(R.string.account_notif_due)))).performScrollToNode(hasText(str(R.string.account_notif_due)))
            compose.waitForIdle()
            audit("account-notifications", activity)
            // By the semantic action, not a touch: with large text the row can sit under the floating button, which would take the touch.
            compose.onNodeWithText(str(R.string.account_notif_due)).performSemanticsAction(SemanticsActions.OnClick)
            waitFor(str(R.string.notif_ask_title))
            audit("notifications-ask", activity)
            compose.onNodeWithText(str(R.string.notif_ask_later)).performClick()
            compose.waitForIdle()
            // The foot of the page too: its theme choice and the sign-out button sit below the first screen, and the scanner only judges what is on screen.
            // The page is the scrollable that holds the sign-out button, not the first one: on a medium window the navigation rail scrolls too, and comes first.
            val accountPage = hasScrollAction() and hasAnyDescendant(hasText(str(R.string.action_logout)))
            compose.onNode(accountPage).performScrollToNode(hasText(str(R.string.action_logout)))
            // Scrolling to a node stops as soon as it shows; push on to the real end of the page, where the padding clears the floating button.
            repeat(3) { compose.onNode(accountPage).performTouchInput { swipeUp() } }
            compose.waitForIdle()
            audit("account-bottom", activity)
            // (on a wide window the history link is in the pane beside the list, not in the list: open the privacy section first)
            openAccountSection(R.string.account_privacy)
            compose.onNode(hasScrollAction() and hasAnyDescendant(hasText(str(R.string.account_history)))).performScrollToNode(hasText(str(R.string.account_history)))
            compose.waitForIdle()
            compose.onNodeWithText(str(R.string.account_history)).performClick(); waitFor(AuditData.history.first().title)
            audit("history", activity)
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()

            // The pages one level under the account, each with the top bar's ← and its name: where their first line starts under the bar.
            accountSubPage(R.string.account_privacy, R.string.account_my_data, "mydata", activity, scenario, str(R.string.mydata_notice))
            accountSubPage(R.string.account_security, R.string.account_change_password, "password", activity, scenario, str(R.string.pw_new))
            accountSubPage(R.string.account_security, R.string.account_sessions, "sessions", activity, scenario,
                str(R.string.sessions_end_others), str(R.string.sessions_only_this))
            tab(R.string.tab_wallet); waitFor(str(R.string.tab_wallet)); compose.waitForIdle()
            audit("wallet", activity)

            menuFrames(activity)
            openMenu()
            audit("menu", activity)

            // Signed out for each reason, by the real path: the session logs out and the login is what comes next, with the notice of that reason.
            for (reason in LogoutReason.values()) {
                runBlocking { session.logout(reason) }
                waitFor(str(R.string.login_again))
                audit("signedout-${reason.name.lowercase()}", activity)
                runBlocking { session.login(AuditData.EMAIL, "audit-only") }
                waitFor(str(R.string.catalog_theme))
            }
        }
    }

    /**
     * The money and loan states the plain tour does not reach: what is owed (short, covered, nothing), the report of a lost or damaged book,
     * the ticket codes and the fee discounts. Long pages are shot at the top and again a swipe further down. Run on narrow windows:
     * `adb shell am instrument -w -e class <this class>#moneyTour -e uiAudit <label> -e uiMoney 1 -e config <name> shelftap.android.test/androidx.test.runner.AndroidJUnitRunner`.
     */
    @Test
    @SdkSuppress(minSdkVersion = 29) // WindowInspector
    fun moneyTour() {
        assumeTrue("pass -e uiMoney 1 (and uiAudit <label>) to shoot the money and loan states", args.getString("uiMoney") != null)
        val app = instrumentation.targetContext.applicationContext as ShelfTapApp
        val session = installFakes(app.container)
        runBlocking { app.container.themeStore.setForcedEffect(args.getString("tier")) }
        runBlocking { session.restore() }
        val longTitle = AuditData.titles[3].title
        val (late, other) = AuditData.loans
        AuditData.myLoans = listOf(
            late.copy(ticketCode = "PM-000101", replacementVnd = 120_000, report = LoanReport(ReportKind.LOST, ReportSource.MEMBER)),
            other.copy(ticketCode = "PM-000402", replacementVnd = 250_000),
            other.copy(loanId = "l-3", title = AuditData.titles[4].title, ticketCode = "PM-000403", replacementVnd = 90_000, report = LoanReport(ReportKind.DAMAGED, ReportSource.SYSTEM)),
        )
        AuditData.myFines = AuditData.fines + Fine("f-2", "l-gone", 250_000, null, FineKind.LOST)
        val fee = Bill(BillKind.ANNUAL_FEE, amountVnd = 25_000, listPriceVnd = 50_000, discountPercent = 50, since = "2026-11-01")
        val lost = Bill(BillKind.FINE, "f-2", longTitle, 250_000, since = "2026-11-20", fineKind = FineKind.LOST)
        val overdue = Bill(BillKind.FINE, "f-1", late.title, 18_000, since = "2026-11-17", fineKind = FineKind.OVERDUE)
        AuditData.myBills = Bills(listOf(fee, lost, overdue), totalVnd = 293_000, balanceVnd = 100_000, shortfallVnd = 193_000)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            waitFor(str(R.string.welcome_guest))
            runBlocking { session.login(AuditData.EMAIL, "audit-only") }
            waitFor(str(R.string.catalog_theme))

            tab(R.string.tab_loans); waitFor(late.title)
            auditPages("loans", activity, pages = 3)
            press(str(R.string.loans_report))
            waitFor(str(R.string.loans_report_note))
            compose.onNodeWithText(str(R.string.loans_report_lost)).performClick()
            windowsShot("report-dialog", activity)
            compose.onNodeWithText(str(R.string.action_cancel)).performClick()

            tab(R.string.tab_wallet); waitFor(str(R.string.bills_title))
            auditPages("wallet-short", activity, pages = 3)
            toTop()
            press(str(R.string.bills_settle, formatVnd(193_000)))
            waitFor(str(R.string.wallet_topup_pending))
            auditPages("wallet-settle", activity)
            toTop()
            press(str(R.string.action_cancel))

            AuditData.myBills = Bills(listOf(fee, overdue), totalVnd = 43_000, balanceVnd = 100_000)
            tab(R.string.tab_loans); tab(R.string.tab_wallet); waitFor(str(R.string.bills_pay_balance))
            toTop()
            audit("wallet-covered", activity)
            press(str(R.string.bills_pay_balance))
            waitFor(str(R.string.bills_confirm_title))
            windowsShot("wallet-confirm", activity)
            compose.onNodeWithText(str(R.string.action_cancel)).performClick()

            AuditData.myBills = Bills(balanceVnd = 100_000)
            tab(R.string.tab_loans); tab(R.string.tab_wallet); waitFor(str(R.string.bills_none))
            auditPages("wallet-none", activity)

            tab(R.string.tab_reservations); waitFor(AuditData.reservations.first().title)
            auditPages("reservations", activity)
            tab(R.string.tab_account); waitFor(AuditData.me.fullName)
            audit("account", activity)
        }
    }

    private fun toTop() {
        runCatching { compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToIndex(0) }
        compose.waitForIdle()
    }

    /** The top of a list and then [pages] - 1 swipes down it. */
    private fun auditPages(screen: String, activity: MainActivity, pages: Int = 2) {
        toTop()
        for (page in 1..pages) {
            if (page > 1) compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }
            audit("$screen-$page", activity)
        }
    }

    /** A button by its words, scrolled to first when the list has not composed it yet. */
    private fun press(text: String) {
        val button = hasText(text) and hasClickAction()
        runCatching { compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(button) }
        compose.onAllNodes(button).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** Every window of the app (a dialog is one of its own) drawn in-process onto one picture, the ones above the activity dimmed behind. */
    private fun windowsShot(name: String, activity: MainActivity) {
        compose.waitForIdle()
        instrumentation.runOnMainSync {
            val decor = activity.window.decorView
            val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            for (window in WindowInspector.getGlobalWindowViews()) {
                if (window !== decor) canvas.drawColor(0x66000000)
                val at = IntArray(2).also { window.getLocationOnScreen(it) }
                canvas.save()
                canvas.translate(at[0].toFloat(), at[1].toFloat())
                window.draw(canvas)
                canvas.restore()
            }
            File(outDir, config).mkdirs()
            File(outDir, "$config/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /**
     * A composable drawn on its own over the whole window (the self-checkout states cannot be reached on an emulator without NFC),
     * captured by the GPU renderer as `<config>/<name>-hw.png`, then removed. The frame clock is advanced by hand so that endless
     * animations (the rings) do not keep the test from going idle.
     */
    private fun overlayShot(name: String, activity: MainActivity, pad: androidx.compose.ui.unit.Dp = 24.dp, advanceMs: Long = 900, content: @Composable () -> Unit) {
        lateinit var view: ComposeView
        instrumentation.runOnMainSync {
            view = ComposeView(activity).apply {
                setContent {
                    CompositionLocalProvider(LocalEffectTier provides EffectTier.FULL) {
                        ShelfTapTheme {
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(pad), contentAlignment = Alignment.Center) { content() }
                        }
                    }
                }
            }
            (activity.window.decorView as ViewGroup).addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(advanceMs)
        captureHardware(activity.window.decorView)?.let { bmp -> File(outDir, "$config/$name-hw.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        compose.mainClock.autoAdvance = true
        instrumentation.runOnMainSync { (activity.window.decorView as ViewGroup).removeView(view) }
        compose.waitForIdle()
    }

    /**
     * The menu opening and closing, frame by frame: the compose clock is stopped and advanced by hand, and the GPU renderer captures the
     * window at each step (`menu-open-<ms>-hw.png`, `menu-close-<ms>-hw.png`), so the in-between frames can be looked at.
     */
    private fun menuFrames(activity: MainActivity) {
        val burger = compose.onAllNodesWithContentDescription(str(R.string.menu_open))
        if (burger.fetchSemanticsNodes().isEmpty()) return
        compose.mainClock.autoAdvance = false
        val steps = listOf(30, 60, 60, 80, 120) // cumulative: 30, 90, 150, 230, 350 ms
        var at = 0
        burger[0].performClick()
        for (d in steps) {
            compose.mainClock.advanceTimeBy(d.toLong()); at += d
            captureHardware(activity.window.decorView)?.let { bmp -> File(outDir, "$config/menu-open-$at-hw.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        compose.onAllNodesWithContentDescription(str(R.string.menu_close))[0].performClick()
        at = 0
        for (d in listOf(15, 15, 15, 15, 15, 15, 30, 50, 50, 60)) { // fine steps first: the panel is gone within 90 ms
            compose.mainClock.advanceTimeBy(d.toLong()); at += d
            captureHardware(activity.window.decorView)?.let { bmp -> File(outDir, "$config/menu-close-$at-hw.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    /**
     * The compose clock is stopped (the caller did that): advance it by each step and save the window as `<config>/<name>-<elapsed ms>-hw.png`.
     * The frames are what the tool `optimization/ui-ux/tools/frames_to_anim.py` turns into an animation.
     */
    private fun recordFrames(activity: MainActivity, name: String, steps: List<Int>) {
        var at = 0
        for (d in steps) {
            compose.mainClock.advanceTimeBy(d.toLong()); at += d
            captureHardware(activity.window.decorView)?.let { bmp -> File(outDir, "$config/$name-$at-hw.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    /** A control held down: the pressed state, drawn by the GPU renderer, saved as `<config>/<name>-hw.png`. Skipped when the control is not on screen. */
    private fun holdShot(name: String, nodes: androidx.compose.ui.test.SemanticsNodeInteractionCollection, activity: MainActivity, scroll: Boolean = false) {
        if (nodes.fetchSemanticsNodes().isEmpty()) return
        if (scroll) nodes[0].performScrollTo()
        nodes[0].performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(400) // inside a scrolling row the press shows after the tap timeout; then the veil and the shrink run to their held state
        compose.waitForIdle()
        captureHardware(activity.window.decorView)?.let { bmp -> File(outDir, "$config/$name-hw.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        nodes[0].performTouchInput { cancel() } // cancel: a release would click
        compose.waitForIdle()
    }

    /** Text as the app shows it in the device's current language, so the tour works in Vietnamese and in English. */
    private fun str(id: Int, vararg args: Any) = instrumentation.targetContext.getString(id, *args)

    /** The ☰ menu exists on narrow windows only; on a medium or wide window the navigation is always on screen. */
    private fun openMenu() {
        val burger = compose.onAllNodesWithContentDescription(str(R.string.menu_open))
        if (burger.fetchSemanticsNodes().isNotEmpty()) burger[0].performClick()
        compose.waitForIdle()
    }

    /** Opens the menu and picks the entry; the title bar shows the current screen's name too, so the menu entry is the last match. */
    /** The first book: a card of the home (named "title, author, status" for TalkBack) or a row of the list. */
    private fun openFirstTitle() {
        val title = AuditData.titles.first().title
        val cards = compose.onAllNodes(hasContentDescription(title, substring = true))
        // At a large font the banner pushes the strips below the fold, and a lazy list composes only what is on screen: scroll to them.
        repeat(4) {
            if (cards.fetchSemanticsNodes().isEmpty() && compose.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty()) {
                compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }
                compose.waitForIdle()
            }
        }
        if (cards.fetchSemanticsNodes().isNotEmpty()) {
            // Bring the card clear of the floating button before touching it: its centre can sit under the button.
            cards[0].performScrollTo()
            cards[0].performSemanticsAction(SemanticsActions.OnClick) // the action, not a touch: at a large font the card can lie under the button
        } else {
            compose.onAllNodesWithText(title).onFirst().performClick()
        }
    }

    /** The ☰ button is on screen, open (its label is "close menu") or shut. */
    private fun hasBurger() =
        compose.onAllNodesWithContentDescription(str(R.string.menu_open)).fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodesWithContentDescription(str(R.string.menu_close)).fetchSemanticsNodes().isNotEmpty()

    /** Guest: the login entry of the menu, or of the always-visible navigation. */
    private fun loginEntry() {
        val burger = hasBurger()
        if (burger) compose.onAllNodesWithText(str(R.string.login_action)).onLast().performClick()
        else compose.onNodeWithContentDescription(str(R.string.nav_go_to, str(R.string.login_action))).performClick()
        compose.waitForIdle()
    }

    private fun tab(id: Int) {
        val burger = hasBurger()
        if (burger) {
            openMenu()
            // By the row's action, not a touch: the panel fades in, and a touch injected while it is still settling can be refused.
            val rows = compose.onAllNodesWithText(str(id)).filter(hasClickAction())
            compose.waitUntil(5_000) { rows.fetchSemanticsNodes().isNotEmpty() } // the panel is still coming in
            rows.onLast().performSemanticsAction(SemanticsActions.OnClick)
        } else {
            // The always-visible navigation reads each entry as "Go to <name>".
            compose.onNodeWithContentDescription(str(R.string.nav_go_to, str(id))).performClick()
        }
        compose.waitForIdle()
    }

    /** Opens the account entry [entry] (in [section] on a wide window), records the page as [screen] once one of [texts] shows, and comes back. */
    private fun accountSubPage(section: Int, entry: Int, screen: String, activity: MainActivity, scenario: ActivityScenario<MainActivity>, vararg texts: String) {
        tab(R.string.tab_account); waitFor(AuditData.me.fullName)
        openAccountSection(section)
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText(str(entry)))).performScrollToNode(hasText(str(entry)))
        compose.waitForIdle()
        compose.onAllNodesWithText(str(entry)).filter(hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        waitFor(*texts)
        audit(screen, activity)
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /**
     * On a wide window the groups of the account are rows to choose from, and the chosen one shows in the pane beside; on a narrow one they are only
     * labels over one page (not clickable, and a click on a label could land on the floating button): then there is nothing to open.
     */
    private fun openAccountSection(label: Int) {
        val rows = compose.onAllNodesWithText(str(label)).filter(hasClickAction())
        if (rows.fetchSemanticsNodes().isNotEmpty()) rows[0].performClick()
        compose.waitForIdle()
    }

    private fun waitFor(vararg texts: String) {
        compose.waitUntil(15_000) {
            texts.any { compose.onAllNodes(hasText(it, substring = true) or hasContentDescription(it, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.waitForIdle()
    }

    private fun audit(screen: String, activity: MainActivity) {
        compose.waitForIdle()
        lateinit var bitmap: Bitmap
        instrumentation.runOnMainSync {
            val root: View = activity.window.decorView
            bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
        }
        File(outDir, config).mkdirs()
        File(outDir, "$config/$screen.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // The software draw above cannot show what the GPU draws (blur, backdrop layers, shadows). The same tree drawn by the hardware
        // renderer into an off-screen buffer can; it is saved beside it, and the checks run on it too (findings-hw-<config>.tsv).
        val hardware = captureHardware(activity.window.decorView)
        if (hardware != null) File(outDir, "$config/$screen-hw.png").outputStream().use { hardware.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // The tree comes from the system through UiAutomation, as Accessibility Scanner gets it; FLAG_SECURE does not hide it.
        var rootNode = uiAutomation.rootInActiveWindow
        for (attempt in 1..20) {
            if (rootNode != null) break
            Thread.sleep(500) // the window can be momentarily inactive right after launch or a configuration change
            rootNode = uiAutomation.rootInActiveWindow
        }
        rootNode ?: error("no accessibility root for $screen")
        val hierarchy = AccessibilityHierarchyAndroid.newBuilder(rootNode, instrumentation.targetContext).build()
        val elements = hierarchy.activeWindow.allViews.size
        val elementRows = hierarchy.activeWindow.allViews.joinToString("") { e ->
            "$config\t$screen\t${e.className}\t${e.text}\t${e.contentDescription}\t${e.boundsInScreen}\tclickable=${e.isClickable}\n"
        }
        val checks = AccessibilityCheckPreset.getAccessibilityHierarchyChecksForPreset(AccessibilityCheckPreset.LATEST)
        File(outDir, "checks.txt").writeText(checks.joinToString("\n") { it.javaClass.simpleName } + "\n") // what "0 findings" was checked against
        fun run(image: Bitmap): List<AccessibilityHierarchyCheckResult> {
            val params = Parameters().apply { putScreenCapture(BitmapImage(image)) }
            return checks
                .flatMap { it.runCheckOnHierarchy(hierarchy, null, params) }
                .filter { it.type == AccessibilityCheckResultType.ERROR || it.type == AccessibilityCheckResultType.WARNING }
        }
        // The page scrolls under the top bar and under the floating button, and the soft band there fades what passes under it (by design,
        // plan 5.5): text there is lighter than its own colour, which the checker cannot know. A finding on an element that reaches into
        // those bands is marked `under_bar` (the last column), so it can be counted apart from a finding on the page itself.
        val density = activity.resources.displayMetrics.density
        val bars = activity.window.decorView.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemBars())
        val topBand = (bars?.top ?: 0) + Spacing.touch.value * density
        val bottomBand = bitmap.height - ((bars?.bottom ?: 0) + Spacing.pillClearance.value * density)
        fun underBar(r: AccessibilityHierarchyCheckResult): Boolean {
            val b = r.element?.boundsInScreen ?: return false
            return r.sourceCheckClass.simpleName == "TextContrastCheck" && (b.top < topBand || b.bottom > bottomBand)
        }
        fun write(name: String, rows: List<AccessibilityHierarchyCheckResult>) {
            val tsv = File(outDir, name)
            if (!tsv.exists()) tsv.writeText("config\tscreen\tcheck\ttype\telement\tbounds\tmessage\tunder_bar\n")
            tsv.appendText(
                rows.joinToString("") { r ->
                    val e = r.element
                    val what = listOfNotNull(e?.className?.toString()?.substringAfterLast('.'), e?.text?.toString(), e?.contentDescription?.toString())
                        .joinToString(" | ")
                    listOf(config, screen, r.sourceCheckClass.simpleName, r.type.name, what, e?.boundsInScreen?.toString().orEmpty(), r.getMessage(Locale.ENGLISH).toString(), if (underBar(r)) "yes" else "no")
                        .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') } + "\n"
                },
            )
        }
        val results = run(bitmap)
        write("findings-$config.tsv", results)
        if (hardware != null) write("findings-hw-$config.tsv", run(hardware))
        File(outDir, "elements-$config.tsv").appendText(elementRows)
        File(outDir, "screens-$config.tsv").appendText("$config\t$screen\t$elements\t${results.size}\n")
    }

    /** The window's view tree drawn by the GPU renderer into an off-screen buffer (not the screen, so FLAG_SECURE is not involved). Null if the device cannot. */
    private fun captureHardware(root: View): Bitmap? = try {
        val w = root.width
        val h = root.height
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
        val node = RenderNode("ui-audit")
        node.setPosition(0, 0, w, h)
        instrumentation.runOnMainSync {
            val canvas = node.beginRecording(w, h)
            root.draw(canvas)
            node.endRecording()
        }
        val renderer = HardwareRenderer()
        renderer.setSurface(reader.surface)
        renderer.setContentRoot(node)
        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        var image: android.media.Image? = null
        for (attempt in 1..20) { image = reader.acquireLatestImage(); if (image != null) break; Thread.sleep(50) }
        val buffer = image?.hardwareBuffer
        val copy = buffer?.let { Bitmap.wrapHardwareBuffer(it, null)?.copy(Bitmap.Config.ARGB_8888, false) }
        image?.close(); renderer.destroy(); reader.close(); node.discardDisplayList()
        copy
    } catch (e: Throwable) {
        android.util.Log.w("UiAudit", "no hardware capture: $e")
        null
    }

    /** Session over a fake auth API and an in-memory vault; repository over [AuditData]. Returns the new session. */
    private fun installFakes(container: AppContainer): SessionManager {
        val vault = AuditVault()
        val session = SessionManager(AuditData.AuthApiFake, vault, { "device-audit" }, { "ok" })
        val repository = Repository(AuditData.ApiFake, session)
        // The money pass changes these and the process is shared with the other tests: every run starts from the defaults.
        AuditData.myBills = Bills()
        AuditData.myLoans = AuditData.loans
        AuditData.myFines = AuditData.fines
        setField(container, "vault", vault)
        setField(container, "session", session)
        setField(container, "repository", repository)
        return session
    }

    private fun setField(target: Any, name: String, value: Any) {
        val f = target.javaClass.getDeclaredField(name)
        f.isAccessible = true
        f.set(target, value)
    }
}
