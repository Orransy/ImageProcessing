package com.example.imageprocessinglab.core

import com.example.imageprocessinglab.benchmark.BenchmarkConfig
import com.example.imageprocessinglab.core.memory.BitmapReusePool
import com.example.imageprocessinglab.core.memory.FixedBufferPool

/**
 * Tham số của phần core (E1, E2, E6). Mặc định lấy từ [BenchmarkConfig] để Bật/Tắt pool trên
 * giao diện vẫn có tác dụng như cũ.
 */
data class CoreOptions(
    /** E2: Bitmap pool theo byte + inBitmap. */
    val bitmapPool: Boolean,
    /** E2: Buffer pool có giới hạn. */
    val bufferPool: Boolean,
    /** E1: thu nhỏ ngay khi giải mã bằng inDensity (chỉ có tác dụng với engine Skia). */
    val oneShotScale: Boolean = true,
    val bitmapPoolMaxBytes: Long = BitmapReusePool.DEFAULT_MAX_BYTES,
    val maxBuffers: Int,
    val bufferCapacity: Int = FixedBufferPool.DEFAULT_CAPACITY,
    /** Cấp sẵn toàn bộ buffer lúc khởi tạo (đúng mô hình "cấp sẵn N buffer" trong đề bài). */
    val preallocateBuffers: Boolean = false
) {
    companion object {
        fun from(config: BenchmarkConfig): CoreOptions = CoreOptions(
            bitmapPool = config.bitmapPool,
            bufferPool = config.bufferPool,
            maxBuffers = FixedBufferPool.defaultMaxBuffers(config.threads)
        )
    }
}
