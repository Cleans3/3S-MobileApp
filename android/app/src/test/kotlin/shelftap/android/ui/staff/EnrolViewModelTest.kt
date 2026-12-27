package shelftap.android.ui.staff

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import shelftap.android.data.StaffRepository

/** The tagging loop against [FakeDesk]: it answers at once, so each call is finished when it returns. */
@OptIn(ExperimentalCoroutinesApi::class)
class EnrolViewModelTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private val desk = FakeDesk()
    private val vm by lazy { EnrolViewModel(StaffRepository(desk)) }
    private val state get() = vm.state.value
    private fun tap(tag: String) = vm.scanned(BookCode(tag, isTag = true))
    private fun scan(code: String) = vm.scanned(BookCode(code, isTag = false))

    @Test
    fun newCopiesOneStickerAfterAnother() {
        scan(FakeDesk.ISBN)
        vm.setShelf("A-02")
        tap("T1")
        tap("T1") // still on the reader
        tap("T2")

        assertEquals(listOf("create T1 A-02", "create T2 A-02"), desk.calls)
        assertEquals(2, state.savedCount)
        assertEquals("T2", state.saved?.tagId)
        assertEquals(EnrolTarget.NewCopy, state.target)
        assertEquals("A-02", state.shelf)
        assertNull(state.problem)
    }

    @Test
    fun untaggedCopiesTakeTheirStickersInTurnThenNewCopies() {
        desk.add("1")
        desk.add("2")
        scan(FakeDesk.ISBN)
        tap("T1")
        tap("T2")
        tap("T3")

        assertEquals(listOf("tag 1 T1 false", "tag 2 T2 false", "create T3 null"), desk.calls)
    }

    @Test
    fun aCopyReadByBarcodeWaitsForTheNextBarcode() {
        desk.add("1")
        desk.add("2")
        scan("BC-2")
        tap("T1")

        assertEquals(listOf("tag 2 T1 false"), desk.calls)
        assertNull(state.target)
        tap("T2")
        assertEquals(EnrolProblem.ChooseCopy, state.problem)
        assertEquals(1, desk.calls.size)
    }

    @Test
    fun aTagInUseShowsTheBookThatHasIt() {
        desk.add("1", tagId = "T1")
        desk.add("2")
        scan(FakeDesk.ISBN)
        tap("T1")

        val problem = assertIs<EnrolProblem.TagInUse>(state.problem)
        assertEquals("1", problem.at.copy?.copyId)
        assertEquals(0, state.savedCount)
        assertNull(state.unconfirmed)
    }

    @Test
    fun aCopyWithAnotherStickerAsksBeforeReplacing() {
        desk.add("1", tagId = "OLD")
        scan("BC-1")
        tap("T1")
        assertIs<EnrolProblem.CopyHasTag>(state.problem)

        vm.replaceTag()
        assertEquals("T1", desk.copies.single().tagId)
        assertEquals(1, state.savedCount)
    }

    @Test
    fun aLostAnswerDoesNotMakeASecondCopy() {
        scan(FakeDesk.ISBN)
        desk.loseNextAnswer = true
        tap("T1")
        assertNotNull(state.unconfirmed)

        tap("T2") // nothing else is saved until T1 is settled
        assertEquals(EnrolProblem.ConfirmFirst, state.problem)
        vm.otherBook()
        assertNotNull(state.title)

        tap("T1")
        assertNull(state.unconfirmed)
        assertEquals(1, state.savedCount)
        assertEquals(1, desk.copies.size)
    }

    @Test
    fun aSaveThatNeverArrivedIsSentAgain() {
        desk.add("1")
        scan(FakeDesk.ISBN)
        desk.failNextSave = true
        tap("T1")
        tap("T1")

        assertEquals("T1", desk.copies.single().tagId)
        assertEquals(1, state.savedCount)
    }

    @Test
    fun skippingAnUnconfirmedStickerReadsTheCopiesAgain() {
        scan(FakeDesk.ISBN)
        desk.loseNextAnswer = true
        tap("T1")
        vm.skipUnconfirmed()

        assertNull(state.unconfirmed)
        assertEquals(listOf("T1"), state.copies.map { it.tagId })
    }

    @Test
    fun anUnknownIsbnOpensTheShortFormAndOtherUnknownCodesChangeNothing() {
        tap("BLANK")
        assertEquals(EnrolProblem.ScanBookFirst, state.problem)
        scan("junk")
        assertIs<EnrolProblem.UnknownCode>(state.problem)
        assertNull(state.newIsbn)

        scan("978-1-4028-9462-6")
        assertEquals("9781402894626", state.newIsbn)
        vm.createTitle(" New ", "A, B;", "")
        assertEquals("title 9781402894626 [A, B]", desk.calls.single())
        assertEquals("New", state.title?.title)
        assertEquals(EnrolTarget.NewCopy, state.target)
    }
}
