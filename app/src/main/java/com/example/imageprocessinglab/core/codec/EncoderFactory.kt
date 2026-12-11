package com.example.imageprocessinglab.core.codec

import android.os.Build
import com.example.imageprocessinglab.core.memory.FixedBufferPool

/**
 * Chọn bộ mã hoá cho một profile (E6). Nếu máy không hỗ trợ định dạng yêu cầu thì thay bằng
 * WebP lossy CÙNG quality và trả về [note] giải thích, để log/báo cáo ghi rõ đây là kết quả
 * thay thế (main thay AVIF bằng WebP nhưng vẫn ghi nhãn "AVIF" trong bảng kết quả).
 */
object EncoderFactory {

    class Choice(val encoder: ImageEncoder, val note: String?) {
        val substituted: Boolean get() = note != null
    }

    fun create(requested: CodecProfile, buffers: FixedBufferPool): Choice {
        val format = requested.format
        if (format == OutputFormat.AVIF) {
            if (CodecCapabilities.avifEncodeSupported && Build.VERSION.SDK_INT >= CodecCapabilities.AVIF_MIN_ENCODE_SDK) {
                return Choice(AvifImageEncoder(requested), null)
            }
            val reason = CodecCapabilities.unsupportedReason(OutputFormat.AVIF)
            val fallback = requested.copy(format = OutputFormat.WEBP_LOSSY)
            return Choice(
                BitmapCompressEncoder(fallback, buffers),
                "AVIF không dùng được ($reason) -> nén ${fallback.describe()} thay thế; " +
                        "kết quả dòng này KHÔNG phải số đo AVIF"
            )
        }
        return Choice(BitmapCompressEncoder(requested, buffers), null)
    }
}
