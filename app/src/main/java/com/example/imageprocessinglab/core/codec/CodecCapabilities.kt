package com.example.imageprocessinglab.core.codec

import android.media.MediaCodecList
import android.os.Build

/**
 * Máy đang chạy hỗ trợ định dạng nào (E6). Kiểm tra một lần rồi nhớ lại.
 *
 *  - JPEG: mọi máy.
 *  - WebP lossy/lossless: API 30+ có WEBP_LOSSY/WEBP_LOSSLESS riêng; API 26–29 chỉ có
 *    Bitmap.CompressFormat.WEBP (quality < 100 => lossy, = 100 => lossless).
 *  - AVIF nén: cần androidx.heifwriter.AvifWriter + bộ mã hoá AV1 (MediaCodec "video/av01")
 *    + MediaMuxer ghi AV1 vào HEIF (Android 14 / API 34+). Phần lớn máy chưa có bộ mã hoá AV1
 *    phần cứng, khi đó core báo rõ và nén WebP thay thế.
 *  - AVIF giải mã (để đo PSNR/SSIM file đầu ra): Android 12 / API 31+.
 */
object CodecCapabilities {

    const val AVIF_MIN_ENCODE_SDK = 34
    const val AVIF_MIN_DECODE_SDK = 31

    val av1EncoderName: String? by lazy { findEncoder(MIME_AV1) }

    val avifEncodeSupported: Boolean by lazy {
        Build.VERSION.SDK_INT >= AVIF_MIN_ENCODE_SDK && av1EncoderName != null
    }

    val avifDecodeSupported: Boolean
        get() = Build.VERSION.SDK_INT >= AVIF_MIN_DECODE_SDK

    fun isEncodeSupported(format: OutputFormat): Boolean = when (format) {
        OutputFormat.JPEG, OutputFormat.WEBP_LOSSY, OutputFormat.WEBP_LOSSLESS -> true
        OutputFormat.AVIF -> avifEncodeSupported
    }

    /** Lý do không hỗ trợ (để ghi vào log), null nếu hỗ trợ. */
    fun unsupportedReason(format: OutputFormat): String? = when {
        isEncodeSupported(format) -> null
        format == OutputFormat.AVIF && Build.VERSION.SDK_INT < AVIF_MIN_ENCODE_SDK ->
            "AVIF cần Android 14 (API $AVIF_MIN_ENCODE_SDK) trở lên, máy đang chạy API ${Build.VERSION.SDK_INT}"
        format == OutputFormat.AVIF -> "máy không có bộ mã hoá AV1 (MediaCodec $MIME_AV1)"
        else -> "không hỗ trợ"
    }

    fun describe(): String =
        "Codec: JPEG ✓, WebP ✓, AVIF " +
                (if (avifEncodeSupported) "✓ (AV1: $av1EncoderName)" else "✗ (${unsupportedReason(OutputFormat.AVIF)})")

    private fun findEncoder(mime: String): String? =
        try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .firstOrNull { info ->
                    info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
                }
                ?.name
        } catch (t: Throwable) {
            null
        }

    /** Giống MediaFormat.MIMETYPE_VIDEO_AV1 (hằng số đó chỉ có từ API 29, minSdk của app là 26). */
    private const val MIME_AV1 = "video/av01"
}
