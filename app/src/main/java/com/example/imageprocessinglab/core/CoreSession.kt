package com.example.imageprocessinglab.core

import android.graphics.Bitmap
import com.example.imageprocessinglab.benchmark.BenchmarkConfig
import com.example.imageprocessinglab.core.codec.CodecCapabilities
import com.example.imageprocessinglab.core.codec.CodecProfile
import com.example.imageprocessinglab.core.codec.EncoderFactory
import com.example.imageprocessinglab.core.codec.OutputFormat
import com.example.imageprocessinglab.core.decode.OptimizedDecoder
import com.example.imageprocessinglab.core.decode.Scaler
import com.example.imageprocessinglab.core.memory.BitmapReusePool
import com.example.imageprocessinglab.core.memory.FixedBufferPool
import com.example.imageprocessinglab.processing.ReusableBuffer
import java.io.Closeable
import java.io.File
import java.io.InputStream

/**
 * Điểm vào duy nhất của phần core cho MỘT lần chạy (một batch ảnh).
 *
 * ImageProcessor của main gọi vào đây khi BenchmarkConfig.coreOptimized = true; khi = false
 * main chạy y như cũ. API khớp 3 tầng của ImageProcessor để Pipeline / Thread pool /
 * Coroutines dùng được mà không phải sửa:
 *   1) [read]             : đọc byte ảnh nguồn vào buffer mượn từ pool        (I/O)
 *   2) [decodeAndResize]  : giải mã + thu nhỏ (E1) bằng Bitmap pool (E2)       (CPU)
 *   3) [encodeAndWrite]   : nén JPEG/WebP/AVIF (E6) + ghi file                 (CPU + I/O)
 * Sau khi chạy xong gọi [close] để giải phóng pool; nó trả về báo cáo (kèm kiểm tra leak).
 *
 * An toàn đa luồng: mọi thành phần bên trong đều thread-safe; một CoreSession dùng chung cho
 * tất cả luồng của một lần chạy.
 */
class CoreSession(
    config: BenchmarkConfig,
    val options: CoreOptions = CoreOptions.from(config)
) : Closeable {

    val stats = CoreStats()

    val bitmapPool = BitmapReusePool(options.bitmapPool, options.bitmapPoolMaxBytes)

    val bufferPool = FixedBufferPool(
        enabled = options.bufferPool,
        maxBuffers = options.maxBuffers,
        initialCapacity = options.bufferCapacity,
        preallocate = options.preallocateBuffers
    )

    private val encoderChoice = EncoderFactory.create(CodecProfile.fromConfig(config), bufferPool)

    /** Cấu hình nén thực sự dùng (AVIF có thể bị thay bằng WebP). */
    val profile: CodecProfile = encoderChoice.encoder.profile

    val extension: String get() = profile.extension

    /** Ghi chú khi phải thay định dạng (để log), null nếu không. */
    val formatNote: String? = encoderChoice.note

    private val decoder = OptimizedDecoder(
        strategy = config.decode,
        maxSide = config.targetMaxSide,
        pool = bitmapPool,
        scaler = Scaler(config.engine),
        stats = stats,
        oneShotScale = options.oneShotScale,
        evenDimensions = profile.format == OutputFormat.AVIF
    )

    private val scratch: ThreadLocal<ByteArray> = ThreadLocal.withInitial { ByteArray(SCRATCH_SIZE) }

    @Volatile
    private var closed = false

    // ------------------------------------------------------------------ tầng 1

    /** Đọc toàn bộ [open] vào một buffer mượn từ pool. Trả lại bằng [releaseBuffer]. */
    fun read(open: () -> InputStream): ReusableBuffer {
        val buffer = bufferPool.acquire()
        try {
            open().use { input ->
                val chunk = scratch.get()!!
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    buffer.write(chunk, 0, n)
                }
            }
        } catch (t: Throwable) {
            bufferPool.release(buffer)
            throw t
        }
        return buffer
    }

    fun releaseBuffer(buffer: ReusableBuffer) = bufferPool.release(buffer)

    // ------------------------------------------------------------------ tầng 2

    fun decodeAndResize(raw: ReusableBuffer): Bitmap = decoder.decode(raw.array, raw.length)

    fun releaseBitmap(bitmap: Bitmap) = bitmapPool.release(bitmap)

    // ------------------------------------------------------------------ tầng 3

    /** Nén [bitmap] theo [profile] và ghi ra [target]. Trả về số byte đã ghi. */
    fun encodeAndWrite(bitmap: Bitmap, target: File): Long {
        var encodeNs = 0L
        var writeNs = 0L
        val bytes = encoderChoice.encoder.encode(bitmap, target) { e, w ->
            encodeNs = e
            writeNs = w
        }
        stats.recordEncode(encodeNs, writeNs, bytes)
        return bytes
    }

    // ------------------------------------------------------------------ báo cáo + đóng

    /** Các dòng báo cáo của core cho lần chạy này. */
    fun report(): List<String> {
        val lines = ArrayList<String>()
        lines.add("Core · ${CodecCapabilities.describe()}")
        lines.add("Core · Định dạng: ${profile.describe()}")
        formatNote?.let { lines.add("Core · ⚠ $it") }
        lines.add("Core · ${stats.describeDecode()}")
        lines.add("Core · ${stats.describeEncode()}")
        lines.add("Core · ${bitmapPool.stats().describe()}")
        lines.add("Core · ${bufferPool.stats().describe()}")
        return lines
    }

    /**
     * Giải phóng pool. Gọi SAU khi mọi luồng đã xong. Trả về báo cáo, kèm dòng cảnh báo leak
     * nếu còn Bitmap/buffer bị mượn mà chưa trả.
     */
    fun closeWithReport(): List<String> {
        val lines = report().toMutableList()
        if (closed) return lines
        closed = true
        val leakedBitmaps = bitmapPool.clear()
        val leakedBuffers = bufferPool.clear()
        lines.add(
            if (leakedBitmaps == 0 && leakedBuffers == 0) {
                "Core · Kiểm tra leak: OK (mọi Bitmap/buffer đã trả về pool)"
            } else {
                "Core · ⚠ LEAK: $leakedBitmaps Bitmap, $leakedBuffers buffer chưa được trả"
            }
        )
        return lines
    }

    override fun close() {
        closeWithReport()
    }

    private companion object {
        const val SCRATCH_SIZE = 64 * 1024
    }
}
