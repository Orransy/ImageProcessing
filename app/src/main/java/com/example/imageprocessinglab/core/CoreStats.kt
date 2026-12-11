package com.example.imageprocessinglab.core

import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.LongAdder

/**
 * Số đo theo từng tầng của core (đa luồng ghi cùng lúc => LongAdder).
 *
 * Bổ sung cho BenchmarkResult của main (chỉ có số tổng): cho E1 thấy RIÊNG thời gian giải mã
 * và bộ nhớ giải mã mỗi ảnh (đầu ra chính của E1 là "Thời gian, RAM"), cho E6 thấy RIÊNG thời
 * gian nén và dung lượng theo định dạng.
 */
class CoreStats {

    private val decodeCount = LongAdder()
    private val decodeNs = LongAdder()
    private val decodeBytes = LongAdder()
    private val maxDecodeBytes = AtomicLong(0)
    private val oneShotScaled = LongAdder()
    private val inBitmapFailures = LongAdder()

    private val encodeCount = LongAdder()
    private val encodeNs = LongAdder()
    private val writeNs = LongAdder()
    private val encodedBytes = LongAdder()

    /**
     * Ghi nhận một lần giải mã.
     * [peakBytes] = tổng byte Bitmap tồn tại cùng lúc trong lần giải mã (ảnh trung gian + ảnh đích).
     * [oneShot] = true nếu đã thu nhỏ ngay khi giải mã (không cần Bitmap trung gian).
     */
    fun recordDecode(ns: Long, peakBytes: Long, oneShot: Boolean) {
        decodeCount.increment()
        decodeNs.add(ns)
        decodeBytes.add(peakBytes)
        maxDecodeBytes.accumulateAndGet(peakBytes) { a, b -> if (a > b) a else b }
        if (oneShot) oneShotScaled.increment()
    }

    fun recordInBitmapFailure() = inBitmapFailures.increment()

    fun recordEncode(encodeNanos: Long, writeNanos: Long, bytes: Long) {
        encodeCount.increment()
        encodeNs.add(encodeNanos)
        writeNs.add(writeNanos)
        encodedBytes.add(bytes)
    }

    val decodes: Long get() = decodeCount.sum()
    val encodes: Long get() = encodeCount.sum()
    val averageDecodeMs: Double get() = avg(decodeNs.sum(), decodes) / 1e6
    val averageDecodeMb: Double get() = avg(decodeBytes.sum(), decodes) / MB
    val maxDecodeMb: Double get() = maxDecodeBytes.get() / MB
    val averageEncodeMs: Double get() = avg(encodeNs.sum(), encodes) / 1e6
    val averageWriteMs: Double get() = avg(writeNs.sum(), encodes) / 1e6
    val averageOutputKb: Double get() = avg(encodedBytes.sum(), encodes) / 1024.0

    fun describeDecode(): String = String.format(
        Locale.US,
        "Giải mã: TB %.1f ms/ảnh, bộ nhớ Bitmap TB %.1f MB/ảnh (lớn nhất %.1f MB), " +
                "thu nhỏ ngay khi giải mã %d/%d ảnh, inBitmap lỗi %d",
        averageDecodeMs, averageDecodeMb, maxDecodeMb,
        oneShotScaled.sum(), decodes, inBitmapFailures.sum()
    )

    fun describeEncode(): String = String.format(
        Locale.US,
        "Nén: TB %.1f ms/ảnh, ghi file TB %.1f ms/ảnh, TB %.1f KB/ảnh",
        averageEncodeMs, averageWriteMs, averageOutputKb
    )

    private fun avg(sum: Long, n: Long): Double = if (n == 0L) 0.0 else sum.toDouble() / n

    private companion object {
        const val MB = 1024.0 * 1024.0
    }
}
