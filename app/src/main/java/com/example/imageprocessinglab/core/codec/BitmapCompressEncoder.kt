package com.example.imageprocessinglab.core.codec

import android.graphics.Bitmap
import android.os.Build
import com.example.imageprocessinglab.core.memory.FixedBufferPool
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * JPEG / WebP bằng Bitmap.compress (libjpeg-turbo và libwebp có sẵn SIMD bên trong Android).
 *
 * Nén vào buffer mượn từ [FixedBufferPool] rồi ghi file bằng MỘT lệnh write: tách được thời
 * gian nén (CPU) và thời gian ghi (I/O), và không tạo mảng byte mới cho mỗi ảnh.
 */
class BitmapCompressEncoder(
    override val profile: CodecProfile,
    private val buffers: FixedBufferPool
) : ImageEncoder {

    private val compressFormat: Bitmap.CompressFormat = compressFormatFor(profile.format)

    /**
     * API 26–29: WebP lossless chỉ đạt được bằng CompressFormat.WEBP + quality 100.
     * API 30+: dùng WEBP_LOSSLESS, quality = công sức nén.
     */
    private val effectiveQuality: Int =
        if (profile.format == OutputFormat.WEBP_LOSSLESS && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            100
        } else {
            profile.quality
        }

    init {
        require(profile.format != OutputFormat.AVIF) { "AVIF dùng AvifImageEncoder" }
    }

    override fun encode(
        bitmap: Bitmap,
        target: File,
        onTiming: (encodeNs: Long, writeNs: Long) -> Unit
    ): Long {
        val out = buffers.acquire()
        try {
            val t0 = System.nanoTime()
            if (!bitmap.compress(compressFormat, effectiveQuality, out)) {
                throw IOException("Nén ${profile.format.label} thất bại")
            }
            val t1 = System.nanoTime()
            FileOutputStream(target).use { it.write(out.array, 0, out.length) }
            val t2 = System.nanoTime()
            onTiming(t1 - t0, t2 - t1)
            return out.length.toLong()
        } finally {
            buffers.release(out)
        }
    }

    companion object {
        @Suppress("DEPRECATION")
        fun compressFormatFor(format: OutputFormat): Bitmap.CompressFormat = when (format) {
            OutputFormat.JPEG -> Bitmap.CompressFormat.JPEG
            OutputFormat.WEBP_LOSSY ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    Bitmap.CompressFormat.WEBP
                }
            OutputFormat.WEBP_LOSSLESS ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSLESS
                } else {
                    Bitmap.CompressFormat.WEBP
                }
            OutputFormat.AVIF -> throw IllegalArgumentException("Bitmap.compress không hỗ trợ AVIF")
        }
    }
}
