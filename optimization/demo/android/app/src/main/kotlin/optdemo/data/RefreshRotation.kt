package optdemo.data

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private class Tokens(val access: String, val refresh: String)

private const val LATENCY_MS = 80L // độ trễ mạng giả lập cho mỗi lượt gọi, được in ra

/** Server xác thực giả chạy ngay trong app. Nhật ký của nó là bằng chứng. */
private class AuthServer(private val checkRevocation: Boolean, private val event: (String) -> Unit) {
    private var generation = 1
    private var revoked = false
    private val expired = mutableSetOf<String>()
    private val used = mutableSetOf<String>()
    var refreshCalls = 0
        private set

    fun signIn() = Tokens("demo-access-1", "demo-refresh-1")
    @Synchronized fun expire(access: String) { expired += access }
    @Synchronized fun signOutEverywhere() { revoked = true; event("server remote_sign_out session=revoked") }

    // region:e2-revoke-before
    /** Chỉ xem hạn dùng ghi trong token, không hỏi phiên còn sống không. */
    private fun rejectByExpiry(access: String): String? =
        if (access in expired) "token_expired" else null
    // endregion:e2-revoke-before

    // region:e2-revoke-after
    /** Mỗi request đều tra trạng thái phiên trước, rồi mới xem hạn dùng. */
    private fun rejectBySession(access: String): String? =
        if (revoked) "session_revoked" else if (access in expired) "token_expired" else null
    // endregion:e2-revoke-after

    suspend fun api(path: String, access: String): Int {
        delay(LATENCY_MS)
        return synchronized(this) {
            val reason = if (checkRevocation) rejectBySession(access) else rejectByExpiry(access)
            val status = if (reason == null) 200 else 401
            event("server GET $path access=$access status=$status" + (reason?.let { " reason=$it" } ?: ""))
            status
        }
    }

    // region:e2-rotation
    /** Mỗi refresh token chỉ dùng được một lần. Thấy lại mã cũ thì coi là bị đánh cắp và thu hồi cả phiên. */
    suspend fun refresh(token: String, caller: String): Tokens? {
        delay(LATENCY_MS)
        return synchronized(this) {
            refreshCalls++
            if (revoked && token !in used) {
                event("server POST /refresh from=$caller token=$token status=400 reason=session_revoked")
                return@synchronized null
            }
            if (!used.add(token)) {
                revoked = true
                event("server POST /refresh from=$caller token=$token status=400 reason=reuse_detected session=revoked")
                return@synchronized null
            }
            generation++
            event("server POST /refresh from=$caller token=$token status=200 issued=demo-access-$generation,demo-refresh-$generation")
            Tokens("demo-access-$generation", "demo-refresh-$generation")
        }
    }
    // endregion:e2-rotation
}

private interface Api {
    suspend fun get(path: String): Int
}

// region:e2-before
private class RefreshOnEvery401(private val server: AuthServer, @Volatile private var tokens: Tokens) : Api {
    override suspend fun get(path: String): Int {
        val status = server.api(path, tokens.access)
        if (status != 401) return status

        val fresh = server.refresh(tokens.refresh, path) ?: return 401
        tokens = fresh
        return server.api(path, fresh.access)
    }
}
// endregion:e2-before

// region:e2-after
private class SingleFlightRefresh(private val server: AuthServer, @Volatile private var tokens: Tokens) : Api {
    private val mutex = Mutex()

    override suspend fun get(path: String): Int {
        val sent = tokens
        val status = server.api(path, sent.access)
        if (status != 401) return status

        val fresh = mutex.withLock {
            // Đã có request khác đổi token trong lúc mình chờ khóa: dùng luôn, không refresh nữa
            if (tokens !== sent) tokens
            else server.refresh(sent.refresh, path)?.also { tokens = it }
        } ?: return 401
        return server.api(path, fresh.access)
    }
}
// endregion:e2-after

/** variant: before, after (4 request cùng gặp 401), revoke-before, revoke-after (đăng xuất từ xa), theft (mã cũ bị dùng lại). */
suspend fun refreshRotation(context: Context, variant: String, log: (String) -> Unit) = withContext(Dispatchers.IO) {
    val origin = SystemClock.elapsedRealtime()
    val event = { text: String -> log("t=${SystemClock.elapsedRealtime() - origin} $text") }
    log("latency_ms=$LATENCY_MS")
    val server = AuthServer(checkRevocation = variant != "revoke-before", event)
    val tokens = server.signIn()

    when (variant) {
        "before", "after" -> {
            server.expire(tokens.access)
            val api = if (variant == "before") RefreshOnEvery401(server, tokens) else SingleFlightRefresh(server, tokens)
            val paths = listOf("/account", "/notices", "/cart", "/suggest")
            val statuses = paths.map { path -> async { api.get(path) } }.awaitAll()
            paths.zip(statuses).forEach { (path, status) -> log("client $path final_status=$status") }
            log("summary refresh_calls=${server.refreshCalls} ok=${statuses.count { it == 200 }} of=${statuses.size}")
            log("next_request final_status=${api.get("/account")}")
        }
        "theft" -> {
            val owner = server.refresh(tokens.refresh, "owner")!!
            server.api("/account", owner.access)
            server.refresh(tokens.refresh, "thief")
            server.api("/account", owner.access)
        }
        else -> {
            server.api("/account", tokens.access)
            server.signOutEverywhere()
            server.api("/account", tokens.access)
        }
    }
}
