package com.example.imageprocessinglab.core.codec

import android.graphics.Bitmap
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.heifwriter.AvifWriter
import java.io.File
import java.io.IOException
import java.util.concurrent.Semaphore

/**
 * AVIF thật (E6, tùy chọn) bằng androidx.heifwriter.AvifWriter: Bitmap -> bộ mã hoá AV1
 * (MediaCodec) -> MediaMuxer ghi file .avif. Main chưa có phần này (AVIF -> WebP).
 *
 * Lưu ý cho báo cáo:
 *  - Mỗi ảnh phải dựng một AvifWriter (MediaCodec + MediaMuxer) nên có chi phí khởi tạo
 *    cố định vài chục ms; throughput AVIF vì thế thấp hơn JPEG/WebP là bình thường.
 *  - Bộ mã hoá AV1 phần cứng thường chỉ cho phép vài phiên cùng lúc => với N luồng, các
 *    luồng chờ nhau ở [sessionGate]. Ghi rõ điều này khi so throughput E6.
 *  - Kích thước ảnh phải chẵn: CoreSession đã yêu cầu tầng giải mã làm tròn xuống số chẵn.
 *  - Nén + ghi file diễn ra cùng lúc trong MediaMuxer nên toàn bộ thời gian tính là "nén".
 */
@RequiresApi(CodecCapabilities.AVIF_MIN_ENCODE_SDK)
class AvifImageEncoder(
    override val profile: CodecProfile,
    maxConcurrentSessions: Int = DEFAULT_SESSIONS
) : ImageEncoder {

    private val sessionGate = Semaphore(maxConcurrentSessions.coerceAtLeast(1))

    init {
        require(profile.format == OutputFormat.AVIF)
        require(Build.VERSION.SDK_INT >= CodecCapabilities.AVIF_MIN_ENCODE_SDK)
    }

    override fun encode(
        bitmap: Bitmap,
        target: File,
        onTiming: (encodeNs: Long, writeNs: Long) -> Unit
    ): Long {
        if (bitmap.width % 2 != 0 || bitmap.height % 2 != 0) {
            throw IOException("AVIF cần kích thước chẵn, nhận ${bitmap.width}x${bitmap.height}")
        }
        sessionGate.acquire()
        try {
            val t0 = System.nanoTime()
            AvifWriter.Builder(
                target.path,
                bitmap.width,
                bitmap.height,
                AvifWriter.INPUT_MODE_BITMAP
            )
                .setQuality(profile.quality)
                .setMaxImages(1)
                // Ảnh lớn hơn 512px được chia ô (tile) — bộ mã hoá phần cứng thường giới hạn kích thước khung
                .setGridEnabled(true)
                .build()
                .use { writer ->
                    writer.start()
                    writer.addBitmap(bitmap)
                    writer.stop(STOP_TIMEOUT_MS)
                }
            val t1 = System.nanoTime()
            onTiming(t1 - t0, 0L)
            val size = target.length()
            if (size <= 0L) throw IOException("AvifWriter không ghi được file")
            return size
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Nén AVIF thất bại: ${e.message}", e)
        } finally {
            sessionGate.release()
        }
    }

    companion object {
        const val DEFAULT_SESSIONS = 2
        const val STOP_TIMEOUT_MS = 15_000L
    }
}
