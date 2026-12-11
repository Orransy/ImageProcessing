package com.example.imageprocessinglab.core.memory

import java.util.Locale

/** Ảnh chụp số liệu của một pool tại một thời điểm (để in ra log / Dashboard). */
data class PoolStats(
    val name: String,
    val enabled: Boolean,
    /** Số lần lấy được đối tượng có sẵn trong pool (không phải cấp phát). */
    val hits: Long,
    /** Số lần phải cấp phát mới. */
    val misses: Long,
    /** Số lần bị đẩy ra khỏi pool vì vượt giới hạn (byte hoặc số lượng). */
    val evictions: Long,
    /** Byte đang nằm chờ trong pool lúc chụp số liệu. */
    val idleBytes: Long,
    /** Byte tối đa từng nằm chờ trong pool. */
    val peakIdleBytes: Long,
    /** Đối tượng đang bị mượn mà chưa trả (sau khi chạy xong phải = 0). */
    val outstanding: Int,
    /** Số lần trả 2 lần / trả đối tượng lạ (pool đã chặn, không đưa vào lại). */
    val doubleReleases: Long,
    /** Thông tin riêng từng loại pool. */
    val extra: String = ""
) {
    val hitRate: Double
        get() = if (hits + misses == 0L) 0.0 else hits * 100.0 / (hits + misses)

    fun describe(): String =
        if (!enabled) {
            String.format(Locale.US, "%s: TẮT (cấp phát mới %d lần)", name, misses)
        } else {
            String.format(
                Locale.US,
                "%s: dùng lại %d / cấp mới %d (%.0f%%), đẩy ra %d, giữ tối đa %.1f MB, " +
                        "đang mượn %d, trả trùng %d%s",
                name, hits, misses, hitRate, evictions, peakIdleBytes / MB,
                outstanding, doubleReleases,
                if (extra.isEmpty()) "" else ", $extra"
            )
        }

    private companion object {
        const val MB = 1024.0 * 1024.0
    }
}
