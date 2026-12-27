package shelftap.android.ui.staff

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.CodeRequest
import shelftap.android.api.DeskLookup
import shelftap.android.api.ReturnResult
import shelftap.android.data.StaffRepository
import shelftap.android.ui.UiText
import shelftap.android.ui.uiText
import shelftap.android.ui.userMessage

enum class ReturnStatus { SENDING, RETURNED, NOT_ON_LOAN, UNKNOWN, FAILED }

data class ReturnItem(
    val id: Int,
    val code: BookCode,
    val status: ReturnStatus = ReturnStatus.SENDING,
    val result: ReturnResult? = null,
    /** Where the book goes now; null when that could not be read. */
    val found: DeskLookup? = null,
    /** It is on the holds shelf. */
    val shelved: Boolean = false,
    val busy: Boolean = false,
    val error: UiText? = null,
) {
    /** Somebody is waiting for this copy: it goes to the holds shelf, not back to the stacks. */
    val forHoldsShelf: Boolean get() = result?.held == true || found?.copy?.hold != null
}

data class ReturnsState(val items: List<ReturnItem> = emptyList(), val notABook: Boolean = false)

/** Returns, tap after tap (Nhận trả). Each book is sent on its own, so a slow answer drops no tap. */
class ReturnViewModel(private val desk: StaffRepository) : ViewModel() {
    private val _state = MutableStateFlow(ReturnsState())
    val state: StateFlow<ReturnsState> = _state.asStateFlow()
    private var lastId = 0

    fun scanned(code: BookCode) {
        if (_state.value.items.any { it.code == code && it.status == ReturnStatus.SENDING }) return
        val item = ReturnItem(++lastId, code)
        _state.update { ReturnsState((listOf(item) + it.items.filterNot { old -> old.code == code && old.status == ReturnStatus.FAILED }).take(KEPT)) }
        send(item.id, code)
    }

    fun notABook() = _state.update { it.copy(notABook = true) }

    fun retry(id: Int) {
        val item = item(id) ?: return
        if (item.status != ReturnStatus.FAILED) return
        change(id) { it.copy(status = ReturnStatus.SENDING, error = null) }
        send(id, item.code)
    }

    /** "I put it on the holds shelf." */
    fun shelve(id: Int) {
        val item = item(id) ?: return
        if (item.busy || item.shelved) return
        change(id) { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                desk.call { toHoldsShelf(CodeRequest(item.code.value)) }
                change(id) { it.copy(busy = false, shelved = true) }
            } catch (e: ApiException) {
                change(id) { it.copy(busy = false, error = e.userMessage()) }
            }
        }
    }

    private fun send(id: Int, code: BookCode) {
        viewModelScope.launch {
            try {
                val result = desk.call { takeReturn(returnRequest(code)) }
                val found = lookUp(code)
                change(id) { it.copy(status = ReturnStatus.RETURNED, result = result, found = found, shelved = found?.copy?.onHoldsShelf == true) }
            } catch (e: ApiException) {
                if (e is ApiException.Http && e.status == 404) notOnLoan(id, code) else failed(id, e.userMessage())
            }
        }
    }

    /** No open loan: an unknown book, or one already returned (the answer of an earlier try was lost). Say where it goes. */
    private suspend fun notOnLoan(id: Int, code: BookCode) {
        val found = lookUp(code)
        val copy = found?.copy
        when {
            copy == null -> change(id) { it.copy(status = ReturnStatus.UNKNOWN) }
            copy.onLoan -> failed(id, uiText(R.string.err_not_found))
            else -> change(id) { it.copy(status = ReturnStatus.NOT_ON_LOAN, found = found, shelved = copy.onHoldsShelf) }
        }
    }

    private suspend fun lookUp(code: BookCode): DeskLookup? =
        try {
            desk.call { lookup(code.value) }
        } catch (_: ApiException) {
            null // the return stands; only the shelf is not known
        }

    private fun failed(id: Int, message: UiText) = change(id) { it.copy(status = ReturnStatus.FAILED, error = message) }

    private fun item(id: Int) = _state.value.items.firstOrNull { it.id == id }

    private fun change(id: Int, block: (ReturnItem) -> ReturnItem) =
        _state.update { s -> s.copy(items = s.items.map { if (it.id == id) block(it) else it }) }

    private companion object {
        const val KEPT = 20
    }
}
