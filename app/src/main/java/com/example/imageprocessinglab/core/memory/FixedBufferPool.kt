package com.example.imageprocessinglab.core.memory

import com.example.imageprocessinglab.processing.ReusableBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Buffer pool CÓ GIỚI HẠN, an toàn đa luồng (E2).
 *
 * Khác với BufferPool của main (giữ tối đa 32 buffer, mỗi buffer tới 32 MB => về lý thuyết
 * có thể giữ ~1 GB, và không giới hạn số buffer đang mượn), pool này:
 *  1. Giới hạn TỔNG số buffer ([maxBuffers]) cả đang mượn lẫn đang rảnh. Buffer được tạo dần
 *     (lazy) tới giới hạn; có thể cấp sẵn bằng [preallocate].
 *  2. Khi hết buffer: chờ tối đa [waitMs] để một luồng khác trả lại (back-pressure giữ peak
 *     memory ổn định). Quá thời gian thì cấp một buffer tạm (tính là "tràn") để KHÔNG bao giờ
 *     deadlock, ví dụ khi Pipeline giữ nhiều buffer trong hàng đợi.
 *  3. Buffer đã phình to quá [maxKeepBytes] (ảnh nguồn rất lớn) bị bỏ khi trả về, tránh pool
 *     giữ mãi các mảng khổng lồ.
 *  4. Chặn trả 2 lần: nếu một buffer bị trả 2 lần, pool KHÔNG đưa nó vào lại (nếu đưa vào,
 *     hai luồng sẽ cùng ghi vào một mảng => hỏng ảnh, lỗi rất khó tìm).
 *  5. Đếm hit/miss/tràn/leak để in ra Dashboard.
 *
 * Khi [enabled] = false: mỗi lần acquire() cấp phát mới (mốc so sánh "không pool" của E2).
 */
class FixedBufferPool(
    val enabled: Boolean,
    private val maxBuffers: Int,
    private val initialCapacity: Int = DEFAULT_CAPACITY,
    private val maxKeepBytes: Int = DEFAULT_MAX_KEEP,
    private val waitMs: Long = DEFAULT_WAIT_MS,
    preallocate: Boolean = false
) {

    private val idle = ArrayBlockingQueue<ReusableBuffer>(maxBuffers.coerceAtLeast(1))
    private val tracker = LeakTracker("buffer")

    private val hits = AtomicLong(0)
    private val misses = AtomicLong(0)
    private val overflows = AtomicLong(0)
    private val dropped = AtomicLong(0)
    private val doubleReleases = AtomicLong(0)
    private val idleBytes = AtomicLong(0)
    private val peakIdleBytes = AtomicLong(0)

    init {
        require(maxBuffers >= 1) { "maxBuffers phải >= 1" }
        if (enabled && preallocate) {
            repeat(maxBuffers) { offerIdle(ReusableBuffer(initialCapacity)) }
        }
    }

    /** Mượn một buffer rỗng (đã reset). Phải trả bằng [release]. */
    fun acquire(): ReusableBuffer {
        if (!enabled) {
            misses.incrementAndGet()
            return ReusableBuffer(initialCapacity).also { tracker.borrow(it) }
        }

        var buffer = pollIdle()
        if (buffer != null) {
            hits.incrementAndGet()
        } else if (idle.size + tracker.outstanding < maxBuffers) {
            // Chưa đủ số buffer tối đa: tạo thêm (lazy)
            misses.incrementAndGet()
            buffer = ReusableBuffer(initialCapacity)
        } else {
            // Đã đủ giới hạn: chờ luồng khác trả lại
            buffer = try {
                idle.poll(waitMs, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
            if (buffer != null) {
                idleBytes.addAndGet(-buffer.array.size.toLong())
                hits.incrementAndGet()
            } else {
                // Không chờ được: cấp buffer tạm, không bao giờ deadlock
                misses.incrementAndGet()
                overflows.incrementAndGet()
                buffer = ReusableBuffer(initialCapacity)
            }
        }

        buffer.reset()
        tracker.borrow(buffer)
        return buffer
    }

    /** Trả buffer về pool. Trả 2 lần sẽ bị bỏ qua (và được đếm). */
    fun release(buffer: ReusableBuffer) {
        if (!tracker.release(buffer)) {
            doubleReleases.incrementAndGet()
            return
        }
        if (!enabled) return

        if (buffer.array.size > maxKeepBytes) {
            dropped.incrementAndGet()
            return
        }
        buffer.reset()
        if (!offerIdle(buffer)) {
            // Pool đầy (buffer này là buffer tạm lúc tràn) -> bỏ cho GC dọn
            dropped.incrementAndGet()
        }
    }

    /** Bỏ toàn bộ buffer rảnh. Trả về số buffer còn đang bị mượn (leak nếu > 0). */
    fun clear(): Int {
        while (pollIdle() != null) {
            // bỏ
        }
        return tracker.outstanding
    }

    val outstanding: Int get() = tracker.outstanding

    fun stats(): PoolStats = PoolStats(
        name = "Buffer pool",
        enabled = enabled,
        hits = hits.get(),
        misses = misses.get(),
        evictions = dropped.get(),
        idleBytes = idleBytes.get(),
        peakIdleBytes = peakIdleBytes.get(),
        outstanding = tracker.outstanding,
        doubleReleases = doubleReleases.get(),
        extra = "tối đa $maxBuffers buffer, tràn ${overflows.get()}"
    )

    private fun pollIdle(): ReusableBuffer? {
        val buffer = idle.poll() ?: return null
        idleBytes.addAndGet(-buffer.array.size.toLong())
        return buffer
    }

    private fun offerIdle(buffer: ReusableBuffer): Boolean {
        if (!idle.offer(buffer)) return false
        val now = idleBytes.addAndGet(buffer.array.size.toLong())
        peakIdleBytes.accumulateAndGet(now) { a, b -> if (a > b) a else b }
        return true
    }

    companion object {
        /** 1 MB: đủ cho phần lớn ảnh nén 1024px và nhiều ảnh nguồn; lớn hơn thì tự nở. */
        const val DEFAULT_CAPACITY = 1024 * 1024

        /** Buffer nở quá 16 MB thì không giữ lại. */
        const val DEFAULT_MAX_KEEP = 16 * 1024 * 1024

        const val DEFAULT_WAIT_MS = 50L

        /** Số buffer mặc định cho N luồng: mỗi luồng cần 1 buffer nguồn + 1 buffer nén, cộng dư cho hàng đợi Pipeline. */
        fun defaultMaxBuffers(threads: Int): Int = threads.coerceIn(1, 8) * 2 + 4
    }
}
