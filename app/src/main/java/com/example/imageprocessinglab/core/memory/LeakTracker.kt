package com.example.imageprocessinglab.core.memory

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Theo dõi đối tượng đang được "mượn" khỏi pool (E2 + kiểm tra leak giai đoạn 4).
 *
 * - [borrow] khi pool giao một đối tượng cho người dùng.
 * - [release] khi đối tượng được trả lại. Trả về false nếu đối tượng không nằm trong danh
 *   sách đang mượn (trả 2 lần, hoặc đối tượng không do pool cấp).
 * - [outstanding] = số đối tượng mượn mà chưa trả: sau khi chạy xong một batch, giá trị này
 *   phải bằng 0, nếu không là có rò rỉ (leak).
 *
 * Dùng ConcurrentHashMap.newKeySet(): Bitmap và ByteArrayOutputStream không override
 * equals/hashCode nên so sánh theo định danh (identity), đúng thứ ta cần.
 */
class LeakTracker(val name: String) {

    private val borrowed: MutableSet<Any> = ConcurrentHashMap.newKeySet()
    private val totalBorrowed = AtomicLong(0)
    private val unknownReleases = AtomicLong(0)

    fun borrow(item: Any) {
        borrowed.add(item)
        totalBorrowed.incrementAndGet()
    }

    fun release(item: Any): Boolean {
        val known = borrowed.remove(item)
        if (!known) unknownReleases.incrementAndGet()
        return known
    }

    /** Đối tượng có đang bị mượn không. */
    fun isBorrowed(item: Any): Boolean = borrowed.contains(item)

    val outstanding: Int get() = borrowed.size

    val borrowCount: Long get() = totalBorrowed.get()

    /** Số lần trả một đối tượng không nằm trong danh sách mượn. */
    val unknownReleaseCount: Long get() = unknownReleases.get()

    /** Quên toàn bộ (gọi khi đóng pool). Trả về số đối tượng còn bị giữ lúc đóng = số leak. */
    fun drain(): Int {
        val leaked = borrowed.size
        borrowed.clear()
        return leaked
    }
}
