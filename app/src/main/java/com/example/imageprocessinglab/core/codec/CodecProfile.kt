package com.example.imageprocessinglab.core.codec

import com.example.imageprocessinglab.benchmark.BenchmarkConfig

/**
 * Cấu hình nén chuẩn cho một định dạng (E6).
 *
 * [quality] 0..100:
 *  - JPEG / WebP lossy / AVIF: chất lượng (cao = đẹp hơn, file lớn hơn).
 *  - WebP lossless: "công sức nén" (cao = chậm hơn, file nhỏ hơn), ảnh không mất dữ liệu.
 */
data class CodecProfile(
    val format: OutputFormat,
    val quality: Int
) {
    init {
        require(quality in 0..100) { "quality phải trong 0..100" }
    }

    val extension: String get() = format.extension

    fun describe(): String =
        if (format.lossy) "${format.label} q=$quality" else "${format.label} effort=$quality"

    companion object {

        /**
         * Mức chất lượng chuẩn đề xuất cho từng định dạng, cho chất lượng nhìn tương đương nhau
         * (khoảng SSIM 0.95–0.97 với ảnh chụp 1024px). Dùng khi muốn so sánh E6 "cùng chất
         * lượng cảm nhận" thay vì "cùng con số quality" (các codec hiểu quality khác nhau).
         * Nhóm QA có thể tinh chỉnh lại bằng số đo SSIM thực tế.
         */
        val STANDARD: Map<OutputFormat, Int> = mapOf(
            OutputFormat.JPEG to 85,
            OutputFormat.WEBP_LOSSY to 80,
            OutputFormat.WEBP_LOSSLESS to 75,
            OutputFormat.AVIF to 70
        )

        /** Profile theo cấu hình người dùng chọn (cùng con số quality cho mọi định dạng). */
        fun fromConfig(config: BenchmarkConfig): CodecProfile =
            CodecProfile(OutputFormat.fromLabel(config.format), config.quality.coerceIn(0, 100))

        /** Profile theo bảng chuẩn [STANDARD]. */
        fun standard(format: OutputFormat): CodecProfile =
            CodecProfile(format, STANDARD.getValue(format))
    }
}
