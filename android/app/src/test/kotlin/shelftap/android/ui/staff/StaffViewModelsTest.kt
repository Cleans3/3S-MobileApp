package shelftap.android.ui.staff

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import shelftap.android.api.Belongs
import shelftap.android.api.ClearRow
import shelftap.android.api.CodeRequest
import shelftap.android.api.CopyHold
import shelftap.android.api.CopyStatus
import shelftap.android.api.DeskCopy
import shelftap.android.api.DeskReturnRequest
import shelftap.android.api.ExitCheck
import shelftap.android.api.Fine
import shelftap.android.api.HoldRow
import shelftap.android.api.Loan
import shelftap.android.api.ReturnResult
import shelftap.android.data.StaffRepository
import shelftap.android.ui.Load

@OptIn(ExperimentalCoroutinesApi::class)
class StaffViewModelsTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun tag(id: String) = BookCode(id, isTag = true)

    @Test
    fun aStickerLeftOnTheReaderCountsOnce() {
        var now = 0L
        val gate = TapGate({ now }, goneAfterMs = 1_000)
        assertTrue(gate.accept("a"))
        repeat(5) {
            now += 900
            assertFalse(gate.accept("a")) // each sighting starts the time anew
        }
        assertTrue(gate.accept("b"))
        assertTrue(gate.accept("a"))
        now += 1_000
        assertTrue(gate.accept("a"))
    }

    @Test
    fun theNextActionFollowsWhereTheCopyBelongs() {
        val desk = FakeDesk()
        fun next(belongs: Belongs, onHoldsShelf: Boolean = false, tagId: String? = "T") =
            nextAction(desk.found(DeskCopy("c", "b", tagId, onHoldsShelf = onHoldsShelf, belongs = belongs)))

        assertEquals(ScanAction.ADD_COPY, nextAction(desk.found(null)))
        assertEquals(ScanAction.TAKE_RETURN, next(Belongs.READER))
        assertEquals(ScanAction.TO_HOLDS_SHELF, next(Belongs.HOLDS_SHELF))
        assertNull(next(Belongs.HOLDS_SHELF, onHoldsShelf = true))
        assertEquals(ScanAction.TO_OPEN_SHELF, next(Belongs.OPEN_SHELF, onHoldsShelf = true))
        assertEquals(ScanAction.TAG, next(Belongs.OPEN_SHELF, tagId = null))
        assertNull(next(Belongs.OPEN_SHELF))
        assertNull(next(Belongs.OFF_SHELF, tagId = null))
    }

    private fun row(id: String, staged: Boolean) =
        HoldRow(id, "t1", "Dune", "c$id", "BC-$id", ticketCode = "TK-$id", onHoldsShelf = staged, tagId = "T$id")

    @Test
    fun aTapOnTheHoldsShelfDoesTheMoveOfItsList() {
        val desk = object : FakeDesk() {
            override suspend fun holds() = listOf(row("1", staged = false), row("2", staged = true))
            override suspend fun toClear() = listOf(ClearRow("c3", "t1", "Dune", barcode = "BC-3", tagId = "T3"))
            override suspend fun toHoldsShelf(body: CodeRequest): HoldRow {
                calls += "holds ${body.code}"
                return if (body.code == "BC-9") throw conflict() else row("1", staged = true)
            }
            override suspend fun toOpenShelf(body: CodeRequest): DeskCopy {
                calls += "open ${body.code}"
                return DeskCopy("c3", "BC-3", belongs = Belongs.OPEN_SHELF)
            }
        }
        val vm = HoldsViewModel(StaffRepository(desk))
        vm.load()
        val lists = assertIs<Load.Ready<HoldLists>>(vm.state.value.lists).value
        assertEquals(listOf("1"), lists.fetch.map { it.reservationId })
        assertEquals(listOf("2"), lists.waiting.map { it.reservationId })

        vm.scanned(tag("T1"))
        vm.scanned(tag("T2")) // already there, waiting for the reader
        vm.scanned(tag("T3"))
        vm.scanned(BookCode("BC-9", isTag = false))

        assertEquals(listOf("holds T1", "open T3", "holds BC-9"), desk.calls)
        assertTrue(vm.state.value.failed)
    }

    private fun loan(barcode: String) = Loan("l", "c", "t1", "Dune", barcode, "2026-12-01T00:00:00Z", "2026-12-15T00:00:00Z", null, 0, false)

    @Test
    fun aReturnSaysWhereTheBookGoesAndCanBeShelvedOnce() {
        val desk = object : FakeDesk() {
            override suspend fun takeReturn(body: DeskReturnRequest): ReturnResult {
                calls += "return ${body.tagId} ${body.barcode}"
                if (body.tagId != "T1") throw notFound()
                return ReturnResult(loan("BC-1"), Fine("f", "l", 5_000), held = true)
            }
            override suspend fun toHoldsShelf(body: CodeRequest): HoldRow {
                calls += "holds ${body.code}"
                return row("1", staged = true)
            }
        }
        desk.add("1", tagId = "T1")
        desk.add("2", tagId = "T2")
        val vm = ReturnViewModel(StaffRepository(desk))
        vm.scanned(tag("T1"))
        val first = vm.state.value.items.single()
        assertEquals(ReturnStatus.RETURNED, first.status)
        assertTrue(first.forHoldsShelf)
        vm.shelve(first.id)
        vm.shelve(first.id)
        assertTrue(vm.state.value.items.single().shelved)

        vm.scanned(tag("T2")) // nothing open: already returned
        vm.scanned(BookCode("nope", isTag = false))
        assertEquals(listOf(ReturnStatus.UNKNOWN, ReturnStatus.NOT_ON_LOAN, ReturnStatus.RETURNED), vm.state.value.items.map { it.status })
        assertEquals(listOf("return T1 null", "holds T1", "return T2 null", "return null nope"), desk.calls)
    }

    @Test
    fun theExitVerdictIsAlwaysTheLastBooks() {
        val slow = CompletableDeferred<ExitCheck>()
        val desk = object : FakeDesk() {
            override suspend fun exitCheck(body: CodeRequest) = when (body.code) {
                "slow" -> slow.await()
                "gone" -> throw notFound()
                else -> ExitCheck("c", "Dune", barcode = "BC", onLoan = false)
            }
        }
        val vm = ExitViewModel(StaffRepository(desk))
        vm.scanned(tag("slow"))
        assertEquals(ExitState.Checking, vm.state.value)
        vm.scanned(tag("kept"))
        slow.complete(ExitCheck("c", "Other", barcode = "BC", onLoan = true))
        assertFalse(assertIs<ExitState.Checked>(vm.state.value).check.onLoan)

        vm.scanned(tag("gone"))
        assertEquals(ExitState.Unknown, vm.state.value)
        assertEquals(3, vm.taps)
    }

    @Test
    fun aWithdrawnCopyIsNotOfferedASticker() {
        val desk = FakeDesk()
        assertTrue(desk.add("1").needsTag())
        assertFalse(desk.add("2", onLoan = true).needsTag())
        assertFalse(desk.add("3").copy(status = CopyStatus.LOST).needsTag())
        assertNull(isbnOf("BC-1"))
        assertEquals("080442957X", isbnOf("0-8044-2957-x"))
        assertNull(CopyHold("r").ticketCode)
    }
}
