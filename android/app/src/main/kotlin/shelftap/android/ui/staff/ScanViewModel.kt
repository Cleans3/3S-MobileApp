package shelftap.android.ui.staff

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.Belongs
import shelftap.android.api.CodeRequest
import shelftap.android.api.DeskLookup
import shelftap.android.api.DeskReturnRequest
import shelftap.android.api.ReturnResult
import shelftap.android.data.StaffRepository
import shelftap.android.ui.UiText
import shelftap.android.ui.uiText
import shelftap.android.ui.userMessage

/** The one next thing to do with a scanned book. */
enum class ScanAction { TAKE_RETURN, TO_HOLDS_SHELF, TO_OPEN_SHELF, TAG, ADD_COPY }

internal fun nextAction(found: DeskLookup): ScanAction? {
    val copy = found.copy ?: return ScanAction.ADD_COPY
    return when (copy.belongs) {
        Belongs.READER -> ScanAction.TAKE_RETURN
        Belongs.HOLDS_SHELF -> ScanAction.TO_HOLDS_SHELF.takeIf { !copy.onHoldsShelf }
        Belongs.OPEN_SHELF -> when {
            copy.onHoldsShelf -> ScanAction.TO_OPEN_SHELF
            copy.tagId == null -> ScanAction.TAG
            else -> null
        }
        Belongs.OFF_SHELF -> null
    }
}

/** A desk return names the book by its sticker or by its barcode. */
internal fun returnRequest(code: BookCode) = if (code.isTag) DeskReturnRequest(tagId = code.value) else DeskReturnRequest(barcode = code.value)

data class ScanState(
    val code: BookCode? = null,
    val found: DeskLookup? = null,
    val unknown: Boolean = false,
    val busy: Boolean = false,
    /** What the last action did. */
    val returned: ReturnResult? = null,
    val error: UiText? = null,
)

/** The home screen (Quét): any book, where it belongs, and the next action. The latest scan wins. */
class ScanViewModel(private val desk: StaffRepository) : ViewModel() {
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()
    private var job: Job? = null

    fun scanned(code: BookCode) {
        job?.cancel()
        _state.value = ScanState(code = code, busy = true)
        job = viewModelScope.launch { look(code) }
    }

    fun notABook() {
        job?.cancel()
        _state.value = ScanState(error = uiText(R.string.err_not_book_tag))
    }

    /** Takes the return or moves the book; the answer is then read again, so the next action follows from it. */
    fun act(action: ScanAction) {
        val s = _state.value
        val code = s.code ?: return
        if (s.busy) return
        _state.update { it.copy(busy = true, error = null, returned = null) }
        job = viewModelScope.launch {
            try {
                when (action) {
                    ScanAction.TAKE_RETURN -> {
                        val result = desk.call { takeReturn(returnRequest(code)) }
                        _state.update { it.copy(returned = result) }
                    }
                    ScanAction.TO_HOLDS_SHELF -> desk.call { toHoldsShelf(CodeRequest(code.value)) }
                    ScanAction.TO_OPEN_SHELF -> desk.call { toOpenShelf(CodeRequest(code.value)) }
                    ScanAction.TAG, ScanAction.ADD_COPY -> Unit // the tagging screen does these
                }
                look(code)
            } catch (e: ApiException) {
                _state.update { it.copy(busy = false, error = e.userMessage()) }
            }
        }
    }

    private suspend fun look(code: BookCode) {
        try {
            val found = desk.call { lookup(code.value) }
            _state.update { it.copy(found = found, unknown = false, busy = false) }
        } catch (e: ApiException) {
            val unknown = e is ApiException.Http && e.status == 404
            _state.update { it.copy(found = null, unknown = unknown, busy = false, error = if (unknown) null else e.userMessage()) }
        }
    }
}
