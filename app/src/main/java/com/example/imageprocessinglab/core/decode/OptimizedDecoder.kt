package com.example.imageprocessinglab.core.decode

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.annotation.RequiresApi
import com.example.imageprocessinglab.benchmark.DecodeStrategy
import com.example.imageprocessinglab.core.CoreStats
import com.example.imageprocessinglab.core.memory.BitmapReusePool
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Tầng giải mã + resize tối ưu cho E1 (dùng cùng 3 chiến lược DecodeStrategy của main).
 *
 * Những gì main còn thiếu và được bổ sung ở đây:
 *  1. inBitmap: ảnh giải mã (ảnh đầy đủ của Baseline, ảnh inSampleSize) được giải mã THẲNG vào
 *     một Bitmap lấy từ [BitmapReusePool] thay vì cấp phát mới mỗi ảnh. Đây là Bitmap lớn
 *     nhất trong cả quy trình, main chưa tái sử dụng nó.
 *  2. Thu nhỏ một lần (one-shot): inSampleSize + inDensity/inTargetDensity => BitmapFactory
 *     giải mã và thu nhỏ đúng kích thước đích trong cùng một lần, không cần Bitmap trung gian
 *     và bước vẽ Canvas thứ hai (chỉ khi engine = Skia, để E5 vẫn so sánh đúng engine).
 *  3. setTargetSize: tính kích thước đích từ ImageDecoder (ImageInfo.size) thay vì từ
 *     BitmapFactory => bỏ được một lần đọc header bằng BitmapFactory, và kích thước luôn khớp
 *     với hướng ảnh mà ImageDecoder trả về. Kết quả được yêu cầu mutable để trả về pool dùng lại.
 *  4. Đo riêng thời gian và bộ nhớ Bitmap của từng ảnh ([CoreStats]) => đầu ra chính của E1.
 *  5. inBitmap lỗi (định dạng lạ, codec không hỗ trợ) => tự giải mã lại không dùng inBitmap.
 *
 * Bitmap trả về thuộc về người gọi; trả lại bằng [BitmapReusePool.release].
 */
class OptimizedDecoder(
    private val strategy: DecodeStrategy,
    private val maxSide: Int,
    private val pool: BitmapReusePool,
    private val scaler: Scaler,
    private val stats: CoreStats,
    /** Cho phép thu nhỏ ngay khi giải mã (inDensity). Tự tắt nếu engine không phải Skia. */
    oneShotScale: Boolean = true,
    /** Kích thước đích phải chẵn (AVIF). */
    private val evenDimensions: Boolean = false
) {

    private val oneShot = oneShotScale && scaler.isSkia

    fun decode(data: ByteArray, length: Int): Bitmap {
        val start = System.nanoTime()
        val out = when (strategy) {
            DecodeStrategy.BASELINE -> decodeBaseline(data, length)
            DecodeStrategy.SAMPLE_SIZE -> decodeSampled(data, length)
            DecodeStrategy.TARGET_SIZE ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    decodeTargetSize(data, length)
                } else {
                    // API < 28 không có ImageDecoder
                    decodeSampled(data, length)
                }
        }
        stats.recordDecode(System.nanoTime() - start, out.peakBytes, out.oneShot)
        return out.bitmap
    }

    private class Output(val bitmap: Bitmap, val peakBytes: Long, val oneShot: Boolean)

    // ------------------------------------------------------------------ Baseline

    private fun decodeBaseline(data: ByteArray, length: Int): Output {
        val src = readBounds(data, length)
        val dst = DecodeMath.targetSize(src.width, src.height, maxSide, evenDimensions)
        val full = decodeInto(data, length, newOptions(), src)
        val fullBytes = full.allocationByteCount.toLong()
        val result = finishScale(full, dst, tolerance = 0)
        val peak = if (result === full) fullBytes else fullBytes + result.allocationByteCount
        return Output(result, peak, false)
    }

    // ------------------------------------------------------------------ inSampleSize

    private fun decodeSampled(data: ByteArray, length: Int): Output {
        val src = readBounds(data, length)
        val dst = DecodeMath.targetSize(src.width, src.height, maxSide, evenDimensions)
        val sample = DecodeMath.sampleSize(src.width, src.height, dst.width, dst.height)
        val sampled = DecodeMath.sampledSize(src.width, src.height, sample)

        val options = newOptions().apply { inSampleSize = sample }
        var expected = sampled
        val density = if (oneShot) DecodeMath.densityScale(sampled.width, dst.width) else null
        if (density != null) {
            options.inScaled = true
            options.inDensity = density.first
            options.inTargetDensity = density.second
            val scaled = DecodeMath.densityScaledSize(sampled, density.first, density.second)
            // +1 px dư cho sai số làm tròn giữa các codec
            expected = Size(scaled.width + 1, scaled.height + 1)
        }

        val decoded = decodeInto(data, length, options, expected)
        if (density != null) decoded.density = Bitmap.DENSITY_NONE
        val decodedBytes = decoded.allocationByteCount.toLong()

        // Lệch 1 px do làm tròn là chấp nhận được (trừ AVIF cần đúng kích thước chẵn)
        val tolerance = if (density != null && !evenDimensions) 1 else 0
        val result = finishScale(decoded, dst, tolerance)
        val peak = if (result === decoded) decodedBytes else decodedBytes + result.allocationByteCount
        return Output(result, peak, result === decoded && density != null)
    }

    // ------------------------------------------------------------------ setTargetSize

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeTargetSize(data: ByteArray, length: Int): Output {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(data, 0, length))
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // Mutable để sau khi nén xong có thể trả về pool và dùng lại cho ảnh khác
            decoder.isMutableRequired = true
            val size = info.size
            val dst = DecodeMath.targetSize(size.width, size.height, maxSide, evenDimensions)
            decoder.setTargetSize(dst.width, dst.height)
        }
        return Output(bitmap, bitmap.allocationByteCount.toLong(), true)
    }

    // ------------------------------------------------------------------ tiện ích

    private fun readBounds(data: ByteArray, length: Int): Size {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, length, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("Không đọc được kích thước ảnh")
        }
        return Size(bounds.outWidth, bounds.outHeight)
    }

    private fun newOptions(): BitmapFactory.Options = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inMutable = true // bắt buộc khi dùng inBitmap, và để Bitmap trả về pool được
    }

    /**
     * Giải mã vào một Bitmap lấy từ pool (inBitmap) nếu có. [expected] = kích thước tối đa
     * dự kiến của ảnh giải mã ra, để chọn Bitmap đủ chỗ.
     */
    private fun decodeInto(
        data: ByteArray,
        length: Int,
        options: BitmapFactory.Options,
        expected: Size
    ): Bitmap {
        val candidate = pool.obtainForDecode(expected.width, expected.height)
        options.inBitmap = candidate
        try {
            val bitmap = BitmapFactory.decodeByteArray(data, 0, length, options)
            if (bitmap == null) {
                candidate?.let(pool::release)
                throw IOException("Giải mã thất bại")
            }
            if (candidate != null && bitmap !== candidate) pool.release(candidate)
            return bitmap
        } catch (e: IllegalArgumentException) {
            // "Problem decoding into existing bitmap": giải mã lại không dùng inBitmap
            if (candidate == null) throw e
            stats.recordInBitmapFailure()
            pool.release(candidate)
            options.inBitmap = null
            return BitmapFactory.decodeByteArray(data, 0, length, options)
                ?: throw IOException("Giải mã thất bại")
        }
    }

    /**
     * Nếu [src] đã đúng kích thước [dst] (sai số [tolerance] px) thì trả về luôn, nếu không thì
     * thu nhỏ bằng engine vào một Bitmap từ pool và trả [src] về pool.
     */
    private fun finishScale(src: Bitmap, dst: Size, tolerance: Int): Bitmap {
        if (abs(src.width - dst.width) <= tolerance && abs(src.height - dst.height) <= tolerance) {
            return src
        }
        val target = pool.obtain(dst.width, dst.height)
        try {
            scaler.scale(src, target)
        } catch (t: Throwable) {
            pool.release(target)
            pool.release(src)
            throw t
        }
        pool.release(src)
        return target
    }
}
