package com.example.imageprocessinglab.core.decode

import kotlin.math.max
import kotlin.math.roundToInt

/** Kích thước ảnh (px). */
data class Size(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height
}

/**
 * Các phép tính thuần (không phụ thuộc Android) của tầng giải mã E1, tách riêng để unit test
 * được trên JVM.
 */
object DecodeMath {

    /**
     * Kích thước đích: thu nhỏ để cạnh dài nhất = [maxSide], giữ tỉ lệ, không phóng to.
     * Cách làm tròn giống ImageProcessor của main để kết quả so sánh được với nhau.
     * [evenDimensions] = true: làm tròn xuống số chẵn (bộ mã hoá AV1 của AVIF yêu cầu).
     */
    fun targetSize(srcW: Int, srcH: Int, maxSide: Int, evenDimensions: Boolean = false): Size {
        require(srcW > 0 && srcH > 0) { "Kích thước nguồn không hợp lệ: ${srcW}x$srcH" }
        val longest = max(srcW, srcH)
        val scale = if (longest > maxSide) maxSide.toDouble() / longest else 1.0
        var w = max(1, (srcW * scale).roundToInt())
        var h = max(1, (srcH * scale).roundToInt())
        if (evenDimensions) {
            w = max(2, w and 1.inv())
            h = max(2, h and 1.inv())
        }
        return Size(w, h)
    }

    /**
     * inSampleSize lớn nhất là lũy thừa của 2 sao cho ảnh giải mã vẫn >= kích thước đích ở cả
     * hai chiều (để sau đó chỉ cần thu nhỏ thêm, không phải phóng to => không mất nét).
     */
    fun sampleSize(srcW: Int, srcH: Int, dstW: Int, dstH: Int): Int {
        var sample = 1
        while (srcW / (sample * 2) >= dstW && srcH / (sample * 2) >= dstH) {
            sample *= 2
        }
        return sample
    }

    /**
     * Kích thước ảnh sau khi giải mã với [sample]. libjpeg-turbo (JPEG) làm tròn LÊN, còn các
     * codec khác của Skia làm tròn XUỐNG; ta lấy làm tròn lên để luôn dư chỗ khi chọn inBitmap.
     */
    fun sampledSize(srcW: Int, srcH: Int, sample: Int): Size =
        Size(ceilDiv(srcW, sample), ceilDiv(srcH, sample))

    /**
     * Cặp (inDensity, inTargetDensity) để BitmapFactory tự thu nhỏ ảnh đã giải mã [sampledW]
     * về đúng [dstW] trong CÙNG một lần giải mã (không cần Bitmap trung gian + bước resize).
     * BitmapFactory tính: scale = inTargetDensity / inDensity, rộng ra = (int)(w * scale + 0.5).
     * Trả về null nếu không cần thu nhỏ thêm.
     */
    fun densityScale(sampledW: Int, dstW: Int): Pair<Int, Int>? {
        if (sampledW <= 0 || dstW <= 0 || sampledW == dstW) return null
        return sampledW to dstW
    }

    /** Ước lượng kích thước BitmapFactory trả về khi dùng [densityScale]. */
    fun densityScaledSize(sampled: Size, density: Int, targetDensity: Int): Size {
        val scale = targetDensity.toFloat() / density
        return Size(
            max(1, (sampled.width * scale + 0.5f).toInt()),
            max(1, (sampled.height * scale + 0.5f).toInt())
        )
    }

    /** Số byte một Bitmap ARGB_8888 kích thước [size]. */
    fun argbBytes(size: Size): Long = size.pixels * 4

    private fun ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b
}
