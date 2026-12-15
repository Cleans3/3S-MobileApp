package shelftap.android.update

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import shelftap.android.api.Net

@Serializable
data class RemoteVersion(
    val versionCode: Int,
    val versionName: String,
    val sha256: String,
    val url: String,
    val minVersionCode: Int = 0,
    val publishedAt: String? = null,
)

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val sha256: String,
    val downloadUrl: HttpUrl,
    val minVersionCode: Int,
    val forced: Boolean,
    val publishedAt: String?,
)

sealed interface UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class Invalid(val reason: String) : UpdateCheckResult
    data class Failed(val statusCode: Int? = null, val cause: Throwable? = null) : UpdateCheckResult
}

/**
 * Fetches `/download/version.json` with the pinned OkHttp client, validates metadata and relative-path URL,
 * and compares against [currentVersionCode].
 */
class UpdateChecker(
    private val client: OkHttpClient,
    private val baseUrl: HttpUrl,
    private val currentVersionCode: Int,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun check(): UpdateCheckResult {
        val versionUrl = baseUrl.resolve(VERSION_PATH)
            ?: return UpdateCheckResult.Invalid("cannot resolve version endpoint")
        val request = Request.Builder()
            .url(versionUrl)
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        return try {
            val (code, body) = execute(request)
            if (code !in 200..299) {
                UpdateCheckResult.Failed(statusCode = code)
            } else if (body == null) {
                UpdateCheckResult.Invalid("empty version response")
            } else {
                evaluate(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            UpdateCheckResult.Failed(cause = e)
        }
    }

    fun evaluate(rawJson: String): UpdateCheckResult {
        val remote = try {
            Net.json.decodeFromString<RemoteVersion>(rawJson)
        } catch (_: SerializationException) {
            return UpdateCheckResult.Invalid("malformed version metadata")
        }
        if (remote.versionCode <= 0) {
            return UpdateCheckResult.Invalid("versionCode must be positive")
        }
        if (remote.versionName.isBlank()) {
            return UpdateCheckResult.Invalid("versionName must not be blank")
        }
        if (remote.minVersionCode < 0) {
            return UpdateCheckResult.Invalid("minVersionCode must be non-negative")
        }
        val normalizedSha = remote.sha256.trim().lowercase()
        if (!SHA256_REGEX.matches(normalizedSha)) {
            return UpdateCheckResult.Invalid("invalid sha256")
        }
        val downloadUrl = resolveSafePath(baseUrl, remote.url)
            ?: return UpdateCheckResult.Invalid("invalid download url")

        if (remote.versionCode <= currentVersionCode) {
            return UpdateCheckResult.UpToDate
        }
        val forced = currentVersionCode < remote.minVersionCode
        return UpdateCheckResult.Available(
            UpdateInfo(
                versionCode = remote.versionCode,
                versionName = remote.versionName.trim(),
                sha256 = normalizedSha,
                downloadUrl = downloadUrl,
                minVersionCode = remote.minVersionCode,
                forced = forced,
                publishedAt = remote.publishedAt,
            ),
        )
    }

    private suspend fun execute(request: Request): Pair<Int, String?> = withContext(io) {
        val call = client.newCall(request)
        val handle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) call.cancel()
        }
        try {
            call.execute().use { res -> res.code to res.body.string() }
        } finally {
            handle?.dispose()
        }
    }

    companion object {
        const val VERSION_PATH = "/download/version.json"
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

        /**
         * Accepts only a root-relative path (starting with `/` and not `//`), rejecting any scheme,
         * authority, or host change relative to [baseUrl].
         */
        fun resolveSafePath(baseUrl: HttpUrl, rawUrl: String): HttpUrl? {
            if (rawUrl.isEmpty() || rawUrl.any { it.isWhitespace() || it.isISOControl() }) return null
            if (!rawUrl.startsWith("/") || rawUrl.startsWith("//") || rawUrl.contains('\\')) return null
            if (rawUrl.contains("://")) return null
            val resolved = baseUrl.resolve(rawUrl) ?: return null
            if (resolved.scheme != baseUrl.scheme || resolved.host != baseUrl.host || resolved.port != baseUrl.port) {
                return null
            }
            return resolved
        }
    }
}
