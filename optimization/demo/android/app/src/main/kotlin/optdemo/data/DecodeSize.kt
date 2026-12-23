package optdemo.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Debug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PHOTO = "onitsuka-4288.jpg"
private const val CELL_W = 512
private const val CELL_H = 384

// region:b1-before
private fun decodeBefore(jpeg: ByteArray): Bitmap =
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
// endregion:b1-before

// region:b1-after
private fun decodeAfter(jpeg: ByteArray): Bitmap {
    // Lượt 1: chỉ đọc phần đầu tệp để biết kích thước, chưa cấp phát điểm ảnh
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)

    // Lượt 2: giải nén ở cỡ nhỏ nhất vẫn phủ kín ô hiển thị
    options.inSampleSize = sampleSizeFor(options.outWidth, options.outHeight, CELL_W, CELL_H)
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
}

private fun sampleSizeFor(width: Int, height: Int, cellW: Int, cellH: Int): Int {
    var sample = 1
    while (width / (sample * 2) >= cellW && height / (sample * 2) >= cellH) sample *= 2
    return sample
}
// endregion:b1-after

private fun nativeHeap() = Debug.getNativeHeapAllocatedSize()

private fun javaHeap(): Long {
    Runtime.getRuntime().gc()
    return Runtime.getRuntime().run { totalMemory() - freeMemory() }
}

suspend fun decodeSize(context: Context, variant: String, log: (String) -> Unit) = withContext(Dispatchers.Default) {
    val jpeg = context.assets.open(PHOTO).use { it.readBytes() }
    if (variant == "probe") return@withContext probeSampleSizes(jpeg, log)

    log("file=$PHOTO file_bytes=${jpeg.size} cell=${CELL_W}x$CELL_H")
    val decode = if (variant == "before") ::decodeBefore else ::decodeAfter
    val held = mutableListOf<Bitmap>()
    repeat(3) { i ->
        val java = javaHeap()
        val native = nativeHeap()
        val start = System.nanoTime()
        val bitmap = decode(jpeg)
        val ms = (System.nanoTime() - start) / 1e6
        val nativeDelta = nativeHeap() - native
        held += bitmap
        log(
            "image=${i + 1} size=${bitmap.width}x${bitmap.height} config=${bitmap.config} row_bytes=${bitmap.rowBytes} " +
                "allocation_bytes=${bitmap.allocationByteCount} native_delta=$nativeDelta java_delta=${javaHeap() - java} decode_ms=%.1f".format(ms),
        )
    }
    val full = nativeHeap()
    held.forEach(Bitmap::recycle)
    log("recycle images=${held.size} native_delta=${nativeHeap() - full}")
}

/** Hỏi thẳng bộ giải nén: mỗi inSampleSize cho ra ảnh cỡ nào, tốn bao nhiêu. */
private fun probeSampleSizes(jpeg: ByteArray, log: (String) -> Unit) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val native = nativeHeap()
    val result: Bitmap? = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    log("bounds_only size=${bounds.outWidth}x${bounds.outHeight} mime=${bounds.outMimeType} bitmap=$result native_delta=${nativeHeap() - native}")
    for (sample in listOf(1, 2, 3, 4, 8, 16)) {
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val times = mutableListOf<Double>()
        lateinit var size: String
        repeat(5) {
            val start = System.nanoTime()
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
            times += (System.nanoTime() - start) / 1e6
            size = "${bitmap.width}x${bitmap.height} allocation_bytes=${bitmap.allocationByteCount}"
            bitmap.recycle()
        }
        log("sample=$sample size=$size decode_ms_median=%.1f min=%.1f max=%.1f".format(times.sorted()[2], times.min(), times.max()))
    }
}
