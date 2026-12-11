package com.example.imageprocessinglab.core.codec

/**
 * Định dạng đầu ra của E6. Nhãn [label] khớp với giá trị BenchmarkConfig.format của main
 * ("JPEG", "WebP", "AVIF"), thêm "WebP lossless" làm biến thể tùy chọn.
 */
enum class OutputFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
    /** Có mất dữ liệu không (lossless thì tham số quality = "công sức nén"). */
    val lossy: Boolean
) {
    JPEG("JPEG", "jpg", "image/jpeg", true),
    WEBP_LOSSY("WebP", "webp", "image/webp", true),
    WEBP_LOSSLESS("WebP lossless", "webp", "image/webp", false),
    AVIF("AVIF", "avif", "image/avif", true);

    companion object {
        fun fromLabel(label: String): OutputFormat =
            values().firstOrNull { it.label.equals(label, ignoreCase = true) } ?: JPEG
    }
}
