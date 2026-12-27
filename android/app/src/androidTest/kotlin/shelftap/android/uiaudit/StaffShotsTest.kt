package shelftap.android.uiaudit

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckPreset
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType
import com.google.android.apps.common.testing.accessibility.framework.Parameters
import com.google.android.apps.common.testing.accessibility.framework.uielement.AccessibilityHierarchyAndroid
import com.google.android.apps.common.testing.accessibility.framework.utils.contrast.BitmapImage
import java.io.File
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import shelftap.android.MainActivity
import shelftap.android.R
import shelftap.android.ShelfTapApp
import shelftap.android.api.Reservation
import shelftap.android.api.ReservationStatus
import shelftap.android.api.ShelfTapApi
import shelftap.android.data.Repository
import shelftap.android.data.StaffRepository
import shelftap.android.session.SessionManager
import shelftap.android.ui.AppTopBar
import shelftap.android.ui.LocalContainer
import shelftap.android.ui.staff.BookCode
import shelftap.android.ui.staff.EnrolScreen
import shelftap.android.ui.staff.EnrolViewModel
import shelftap.android.ui.theme.EffectTier
import shelftap.android.ui.theme.LocalEffectTier
import shelftap.android.ui.theme.ShelfTapTheme

/**
 * Screenshots of the librarian screens (and the member's ready reservations) with the answers of [ShotDesk], for looking at.
 * As [UiAuditTest]: the real MainActivity with the container's session and repositories swapped by reflection, the view tree
 * drawn in-process so FLAG_SECURE stays as it is, and the Accessibility Test Framework run on every picture.
 *
 * Skipped unless the instrumentation argument `staffShots` is set. Theme, font scale and language are the device's:
 * `cmd uimode night yes|no`, `settings put system font_scale 1.5`, `cmd locale set-app-locales shelftap.android --locales vi-VN`.
 * Pictures go to `<externalFilesDir>/staff-shots/<screen>-<theme>-<scale>.png`, findings to `findings-<theme>-<scale>.tsv`.
 */
@RunWith(AndroidJUnit4::class)
class StaffShotsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val uiAutomation by lazy {
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).apply {
            serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS }
        }
    }
    private val outDir by lazy { File(context.getExternalFilesDir(null), "staff-shots").apply { mkdirs() } }
    private lateinit var activity: MainActivity
    private lateinit var suffix: String

    private fun str(id: Int, vararg args: Any) = activity.getString(id, *args)

    @Test
    fun shots() {
        assumeTrue("pass -e staffShots 1", InstrumentationRegistry.getArguments().getString("staffShots") != null)
        val app = context.applicationContext as ShelfTapApp
        val desk = ShotDesk()
        val session = installFakes(app, desk)
        runBlocking { session.restore() }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity = it }
            val config = activity.resources.configuration
            val night = config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            suffix = "${if (night) "dark" else "light"}-${config.fontScale}"

            // Signing in: the member's login with the way to the librarian's.
            waitFor(str(R.string.welcome_start))
            tap(str(R.string.welcome_start))
            waitFor(str(R.string.staff_login_title))
            shot("login-member")
            tap(str(R.string.staff_login_title))
            waitFor(str(R.string.staff_username))
            shot("login-staff")

            runBlocking { session.staffLogin("thuthu", "shots-only") }
            waitFor(str(R.string.staff_scan_hint))
            shot("scan-empty")
            tap(str(R.string.staff_type_code))
            shot("scan-typing")
            enter("BC-SHELF"); shot("scan-open-shelf")
            type("BC-LOAN"); shot("scan-with-reader")
            type("BC-HOLD"); shot("scan-holds-shelf")
            type("NOPE"); shot("scan-unknown")
            openMenu(); shot("menu")
            tap(str(R.string.staff_tab_returns), last = true)

            waitFor(str(R.string.staff_return_hint))
            type("BC-PLAIN-RETURN"); type("BC-HELD-RETURN")
            shot("returns-held")
            type("BC-OFFLINE"); shot("returns-failed")

            go(R.string.staff_tab_holds)
            waitFor(str(R.string.staff_holds_hint))
            shot("holds")
            type("BC-HOLD"); shot("holds-staged")
            go(R.string.staff_tab_exit)
            waitFor(str(R.string.staff_exit_ready))
            shot("exit-ready")
            type("BC-LOAN"); shot("exit-green")
            type("BC-SHELF"); shot("exit-red")
            type("NOPE"); shot("exit-unknown")
            type("BC-OFFLINE"); shot("exit-not-checked")

            // The member's ready reservations: one on the holds shelf, one still on its shelf.
            runBlocking { session.logout(); session.login(AuditData.EMAIL, "shots-only") }
            waitFor(str(R.string.catalog_theme))
            go(R.string.tab_reservations)
            waitFor("Nhà giả kim")
            shot("reservations")

            enrol(app, desk)
        }
    }

    /** The tagging screen on its own, under the same bar: a tag tap is the view model's call, as the NFC reader makes it. */
    private fun enrol(app: ShelfTapApp, desk: ShotDesk) {
        scenarioContent {
            CompositionLocalProvider(LocalContainer provides app.container, LocalEffectTier provides EffectTier.LIGHT) {
                ShelfTapTheme {
                    Scaffold(topBar = { AppTopBar(R.string.staff_tab_enrol, menuOpen = false, onMenu = {}) }) { padding ->
                        Box(Modifier.padding(padding)) { EnrolScreen() }
                    }
                }
            }
        }
        waitFor(str(R.string.staff_enrol_scan_book))
        val vm = ViewModelProvider(activity)[EnrolViewModel::class.java] // the screen's own
        fun on(block: EnrolViewModel.() -> Unit) {
            instrumentation.runOnMainSync { vm.block() }
            compose.waitForIdle()
        }
        fun tag(id: String) = on { scanned(BookCode(id, isTag = true)) }

        shot("enrol-scan")
        tag("E0040150AAAA0000"); shot("enrol-blank-sticker")
        on { open(ShotDesk.NEW_ISBN) }; shot("enrol-new-title")
        on { otherBook(); setShelf("A-02"); open(ShotDesk.ISBN) }; shot("enrol-title")
        tag("E0040150AAAA0001"); shot("enrol-saved")
        tag("E0040150AAAA0002"); tag("E0040150AAAA0003"); shot("enrol-saved-run")
        tag("E004015012345678"); shot("enrol-tag-in-use")
        on { open("ST-000103") }; tag("E0040150AAAA0004"); shot("enrol-replace")
        on { replaceTag() }; shot("enrol-replaced")
        on { open(ShotDesk.ISBN) }
        desk.loseNextAnswer = true
        tag("E0040150AAAA0005"); shot("enrol-unconfirmed")
    }

    private fun scenarioContent(content: @androidx.compose.runtime.Composable () -> Unit) {
        instrumentation.runOnMainSync { activity.setContent(content = content) }
        compose.waitForIdle()
    }

    private fun waitFor(text: String) {
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    /** By the semantics action: a touch at a large font can land on a bar that lies over the button. */
    private fun tap(text: String, last: Boolean = false) {
        val nodes = compose.onAllNodes((hasText(text) or hasContentDescription(text)) and hasClickAction())
        compose.waitUntil(5_000) { nodes.fetchSemanticsNodes().isNotEmpty() }
        val node = if (last) nodes.onLast() else nodes.onFirst()
        runCatching { node.performScrollTo() }
        node.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun openMenu() = tap(str(R.string.menu_open))

    private fun go(entry: Int) {
        openMenu()
        tap(str(entry), last = true) // the bar's title has the same words, without a click
    }

    /** "Type the code", the code, confirm: the way a librarian gets past a worn barcode. */
    private fun type(code: String) {
        top()
        tap(str(R.string.staff_type_code))
        enter(code)
    }

    private fun enter(code: String) {
        compose.onAllNodes(hasSetTextAction() and hasContentDescription(str(R.string.staff_code_field))).onFirst().performTextInput(code)
        tap(str(R.string.staff_code_confirm))
        top()
    }

    /** Back to the top of the page without scrolling there: a swipe or a scroll past the top would pull a list into refreshing. */
    private fun top() {
        val scrolled = compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().any {
            (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() ?: 0f) > 0f
        }
        if (!scrolled) return
        val page = compose.onAllNodes(hasScrollAction()).onFirst()
        if (SemanticsActions.ScrollToIndex in page.fetchSemanticsNode().config) page.performScrollToIndex(0)
        else page.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
        compose.waitForIdle()
    }

    private fun canScrollDown() = compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().any {
        val range = it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
        range != null && range.value() < range.maxValue()
    }

    /** The screen as it is, and, when the page is longer, what a scroll shows (`-more`, `-more2`). */
    private fun shot(screen: String) {
        compose.waitForIdle()
        capture(screen)
        var page = 1
        while (page <= 2 && canScrollDown()) {
            compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp(startY = bottom * 0.8f, endY = bottom * 0.2f) }
            compose.waitForIdle()
            capture(if (page == 1) "$screen-more" else "$screen-more$page")
            page++
        }
        if (page > 1) top()
    }

    private fun capture(screen: String) {
        Thread.sleep(350) // entrance and press effects settle
        compose.waitForIdle()
        val bitmap = draw(activity.window.decorView)
        File(outDir, "$screen-$suffix.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val root = uiAutomation.rootInActiveWindow ?: return
        val hierarchy = AccessibilityHierarchyAndroid.newBuilder(root, context).build()
        val parameters = Parameters().apply { putScreenCapture(BitmapImage(bitmap)) }
        val rows = AccessibilityCheckPreset.getAccessibilityHierarchyChecksForPreset(AccessibilityCheckPreset.LATEST)
            .flatMap { it.runCheckOnHierarchy(hierarchy, null, parameters) }
            .filter { it.type == AccessibilityCheckResultType.ERROR || it.type == AccessibilityCheckResultType.WARNING }
            .joinToString("") { r ->
                val e = r.element
                listOf(screen, r.type.name, r.sourceCheckClass.simpleName, "${e?.text ?: e?.contentDescription}", "${e?.boundsInScreen}", r.getMessage(Locale.ENGLISH).toString())
                    .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') } + "\n"
            }
        File(outDir, "findings-$suffix.tsv").appendText(rows)
    }

    /** The window's view tree drawn by the GPU renderer into an off-screen buffer: not the screen, so FLAG_SECURE is not involved. */
    private fun draw(view: View): Bitmap {
        val reader = ImageReader.newInstance(view.width, view.height, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
        val node = RenderNode("staff-shot").apply { setPosition(0, 0, view.width, view.height) }
        instrumentation.runOnMainSync {
            view.draw(node.beginRecording(view.width, view.height))
            node.endRecording()
        }
        val renderer = HardwareRenderer()
        renderer.setSurface(reader.surface)
        renderer.setContentRoot(node)
        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        var image = reader.acquireLatestImage()
        var tries = 0
        while (image == null && tries++ < 20) {
            Thread.sleep(50)
            image = reader.acquireLatestImage()
        }
        val buffer = checkNotNull(image?.hardwareBuffer) { "no frame" }
        val copy = checkNotNull(Bitmap.wrapHardwareBuffer(buffer, null)).copy(Bitmap.Config.ARGB_8888, false)
        image.close(); renderer.destroy(); reader.close(); node.discardDisplayList()
        return copy
    }

    /** Sessions over the fake auth API and an in-memory vault, the desk over [desk], the member's data over [AuditData]. */
    private fun installFakes(app: ShelfTapApp, desk: ShotDesk): SessionManager {
        val session = SessionManager(AuditData.AuthApiFake, AuditVault(), { "device-shots" }, { "ok" })
        val member = object : ShelfTapApi by AuditData.ApiFake {
            override suspend fun reservations() = listOf(
                Reservation("r-2", "t-6", "Nhà giả kim", "2026-12-10T02:00:00Z", "2026-12-21T02:00:00Z", ReservationStatus.READY,
                    holdUntil = "2026-12-31T10:00:00Z", ticketCode = "PM-000123", onHoldsShelf = true, barcode = "ST-000106"),
                Reservation("r-1", "t-2", "Số đỏ", "2026-12-18T02:00:00Z", "2026-12-20T02:00:00Z", ReservationStatus.READY,
                    holdUntil = "2026-12-31T10:00:00Z", ticketCode = "PM-000124", barcode = "ST-000107", shelf = "C-07"),
            )
        }
        set(app.container, "session", session)
        set(app.container, "repository", Repository(member, session))
        set(app.container, "staff", StaffRepository(desk))
        return session
    }

    private fun set(target: Any, name: String, value: Any) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }
}
