package shelftap.android.ui.staff

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ClearRow
import shelftap.android.api.CodeRequest
import shelftap.android.api.ErrorCode
import shelftap.android.api.HoldRow
import shelftap.android.data.StaffRepository
import shelftap.android.ui.Fetches
import shelftap.android.ui.Load
import shelftap.android.ui.UiText
import shelftap.android.ui.toFailed
import shelftap.android.ui.uiText
import shelftap.android.ui.userMessage

/** The three rounds of the holds shelf: bring here, waiting for the reader, take back to the open shelf. */
data class HoldLists(val fetch: List<HoldRow>, val waiting: List<HoldRow>, val clear: List<ClearRow>)

data class HoldsState(
    val lists: Load<HoldLists> = Load.Loading,
    val busy: Boolean = false,
    /** What the last tap did, or why it did nothing; [failed] colours it. */
    val message: UiText? = null,
    val failed: Boolean = false,
)

/** The holds shelf (Kệ đặt trước). A tap on a book does the right move for the list it is in; the server decides. */
class HoldsViewModel(private val desk: StaffRepository) : ViewModel() {
    private val _state = MutableStateFlow(HoldsState())
    val state: StateFlow<HoldsState> = _state.asStateFlow()

    private val fetches = Fetches(viewModelScope)
    val refreshing: StateFlow<Boolean> = fetches.pulling

    fun load() {
        _state.update { it.copy(lists = Load.Loading) }
        fetches.restart { read() }
    }

    fun refresh(pulled: Boolean = false) {
        if (_state.value.lists !is Load.Ready) {
            if (!fetches.running) load()
            return
        }
        fetches.again(pulled) { read() }
    }

    private suspend fun read() {
        try {
            val lists = coroutineScope {
                val holds = async { desk.call { holds() } }
                val clear = async { desk.call { toClear() } }
                val (waiting, fetch) = holds.await().partition { it.onHoldsShelf }
                HoldLists(fetch, waiting, clear.await())
            }
            _state.update { it.copy(lists = Load.Ready(lists)) }
        } catch (e: ApiException) {
            _state.update {
                if (it.lists is Load.Ready) it.copy(message = e.userMessage(), failed = true) else it.copy(lists = e.toFailed())
            }
        }
    }

    fun scanned(code: BookCode) {
        val lists = (_state.value.lists as? Load.Ready)?.value
        fun same(tagId: String?, barcode: String) = if (code.isTag) tagId == code.value else barcode == code.value
        val waiting = lists?.waiting?.firstOrNull { same(it.tagId, it.barcode) }
        when {
            lists?.clear?.any { same(it.tagId, it.barcode) } == true -> putBack(code.value)
            waiting != null -> _state.update { it.copy(message = uiText(R.string.staff_holds_waiting, waiting.ticketCode ?: waiting.barcode), failed = false) }
            else -> stage(code.value) // a book to fetch, or another free copy of its title: the server knows
        }
    }

    fun notABook() = _state.update { it.copy(message = uiText(R.string.err_not_book_tag), failed = true) }

    /** "I put this copy on the holds shelf." */
    fun stage(code: String) = move(
        conflict = R.string.staff_holds_nothing_to_stage,
    ) {
        val row = desk.call { toHoldsShelf(CodeRequest(code)) }
        uiText(R.string.staff_holds_staged, row.title, row.ticketCode ?: row.barcode)
    }

    /** "I put it back on the open shelf." */
    fun putBack(code: String) = move(conflict = R.string.staff_holds_still_wanted) {
        val copy = desk.call { toOpenShelf(CodeRequest(code)) }
        copy.shelf?.let { uiText(R.string.staff_holds_put_back_shelf, copy.barcode, it) } ?: uiText(R.string.staff_holds_put_back, copy.barcode)
    }

    private fun move(conflict: Int, block: suspend () -> UiText) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                val done = block()
                _state.update { it.copy(message = done, failed = false) }
            } catch (e: ApiException) {
                val message = if (e is ApiException.Http && e.code == ErrorCode.CONFLICT) uiText(conflict) else e.userMessage()
                _state.update { it.copy(message = message, failed = true) }
            }
            read() // whatever happened, the lists are what the server says now
            _state.update { it.copy(busy = false) }
        }
    }
}
