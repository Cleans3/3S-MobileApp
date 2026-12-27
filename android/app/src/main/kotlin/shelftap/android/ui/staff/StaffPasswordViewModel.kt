package shelftap.android.ui.staff

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode
import shelftap.android.api.StaffPasswordRequest
import shelftap.android.data.StaffRepository
import shelftap.android.session.SessionManager
import shelftap.android.ui.UiText
import shelftap.android.ui.uiText
import shelftap.android.ui.userMessage

class StaffPasswordViewModel(private val desk: StaffRepository, private val session: SessionManager) : ViewModel() {
    data class UiState(val busy: Boolean = false, val error: UiText? = null)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun change(current: String, new: String) {
        if (_state.value.busy) return
        _state.value = UiState(busy = true)
        viewModelScope.launch {
            _state.value = try {
                desk.call { changePassword(StaffPasswordRequest(current, new)) }
                session.passwordChanged()
                UiState() // this model outlives the session: the next account starts clean
            } catch (e: ApiException) {
                val wrongCurrent = e is ApiException.Http && e.code == ErrorCode.INVALID_CREDENTIALS
                UiState(error = if (wrongCurrent) uiText(R.string.staff_err_current_password) else e.userMessage())
            }
        }
    }
}
