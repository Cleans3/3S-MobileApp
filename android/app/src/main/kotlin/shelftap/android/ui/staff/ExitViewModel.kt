package shelftap.android.ui.staff

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import shelftap.android.api.ApiException
import shelftap.android.api.CodeRequest
import shelftap.android.api.ExitCheck
import shelftap.android.data.StaffRepository
import shelftap.android.ui.UiText
import shelftap.android.ui.userMessage

sealed interface ExitState {
    data object Idle : ExitState
    data object Checking : ExitState

    /** Green when [ExitCheck.onLoan], red otherwise. */
    data class Checked(val check: ExitCheck) : ExitState

    /** A sticker the library does not know, or no book tag at all: red. */
    data object Unknown : ExitState
    data object NotABook : ExitState

    /** No answer: nothing is known, so it must not look like green. */
    data class Failed(val message: UiText) : ExitState
}

/** May this book leave (Kiểm tra cửa ra)? The latest tap wins, so a verdict on screen is always the last book's. */
class ExitViewModel(private val desk: StaffRepository) : ViewModel() {
    private val _state = MutableStateFlow<ExitState>(ExitState.Idle)
    val state: StateFlow<ExitState> = _state.asStateFlow()

    /** Counts the taps, so that the same verdict twice is still shown (and buzzed) as new. */
    var taps = 0
        private set
    private var job: Job? = null

    fun scanned(code: BookCode) {
        job?.cancel()
        taps++
        _state.value = ExitState.Checking
        job = viewModelScope.launch {
            _state.value = try {
                ExitState.Checked(desk.call { exitCheck(CodeRequest(code.value)) })
            } catch (e: ApiException) {
                if (e is ApiException.Http && e.status == 404) ExitState.Unknown else ExitState.Failed(e.userMessage())
            }
        }
    }

    fun notABook() {
        job?.cancel()
        taps++
        _state.value = ExitState.NotABook
    }
}
