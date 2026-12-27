package shelftap.android.data

import shelftap.android.api.ApiException
import shelftap.android.api.ErrorCode
import shelftap.android.api.StaffApi
import shelftap.android.api.apiCall

/** Staff calls. Every failure is an [ApiException]; a forced password change is passed on to the session, as for members. */
class StaffRepository(private val api: StaffApi, private val onPasswordChangeRequired: () -> Unit = {}) {
    suspend fun <T> call(block: suspend StaffApi.() -> T): T =
        try {
            apiCall { api.block() }
        } catch (e: ApiException.Http) {
            if (e.code == ErrorCode.PASSWORD_CHANGE_REQUIRED) onPasswordChangeRequired()
            throw e
        }
}
