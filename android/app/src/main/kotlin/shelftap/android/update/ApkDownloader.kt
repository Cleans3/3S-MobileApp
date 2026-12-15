package shelftap.android.update

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface DownloadResult {
    data class Verified(val file: File) : DownloadResult
    data object ShaMismatch : DownloadResult
    data class Failed(val cause: Throwable) : DownloadResult
}

/**
 * Downloads the release APK into `cacheDir/updates/` using the pinned OkHttp client, reports progress,
 * and verifies SHA-256 via [MessageDigest] before returning the file. Deletes any partial or mismatched file.
 */
class ApkDownloader(
    private val client: OkHttpClient,
    private val cacheDir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    fun updatesDir(): File = File(cacheDir, UPDATES_DIR)

    fun cleanupOldUpdates() {
        val dir = updatesDir()
        if (!dir.exists() || !dir.isDirectory) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile) file.delete()
        }
    }

    suspend fun downloadAndVerify(
        info: UpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): DownloadResult = withContext(io) {
        cleanupOldUpdates()
        val dir = updatesDir().apply { mkdirs() }
        val partFile = File(dir, "shelftap-${info.versionCode}.apk.part")
        val targetFile = File(dir, "shelftap-${info.versionCode}.apk")
        partFile.delete()
        targetFile.delete()

        val request = Request.Builder().url(info.downloadUrl).get().build()
        val call = client.newCall(request)
        var completed = false
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext DownloadResult.Failed(IOException("HTTP ${response.code}"))
                }
                val body = response.body
                val totalBytes = body.contentLength()
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(BUFFER_BYTES)
                var downloaded = 0L
                var lastReported = 0L

                onProgress(0L, totalBytes)
                body.byteStream().use { input ->
                    partFile.outputStream().use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            if (downloaded - lastReported >= PROGRESS_STEP_BYTES) {
                                lastReported = downloaded
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(downloaded, totalBytes)

                if (totalBytes > 0L && downloaded != totalBytes) {
                    return@withContext DownloadResult.Failed(EOFException("incomplete APK download"))
                }

                val actualHex = digest.digest().toHex()
                val expectedHex = info.sha256.lowercase()
                if (!MessageDigest.isEqual(actualHex.toByteArray(), expectedHex.toByteArray())) {
                    partFile.delete()
                    targetFile.delete()
                    return@withContext DownloadResult.ShaMismatch
                }

                if (!partFile.renameTo(targetFile)) {
                    return@withContext DownloadResult.Failed(IOException("failed to stage verified APK"))
                }
                completed = true
                DownloadResult.Verified(targetFile)
            }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: IOException) {
            DownloadResult.Failed(e)
        } finally {
            if (!completed) {
                partFile.delete()
            }
        }
    }

    companion object {
        private const val UPDATES_DIR = "updates"
        private const val BUFFER_BYTES = 16 * 1024
        private const val PROGRESS_STEP_BYTES = 64 * 1024L

        fun ByteArray.toHex(): String = joinToString(separator = "") { "%02x".format(it) }
    }
}
