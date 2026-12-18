package com.example.imageprocessinglab.core.memory

import android.graphics.Bitmap
import java.util.IdentityHashMap

/**
 * Bitmap pool theo DUNG LƯỢNG BYTE, an toàn đa luồng (E2).
 *
 * Điểm khác BitmapPool của main (chỉ tái sử dụng Bitmap trùng khớp đúng (w, h), giới hạn theo
 * số lượng, và chỉ dùng cho Bitmap đích sau resize):
 *  1. Tái sử dụng theo dung lượng: bất kỳ Bitmap rảnh nào có allocationByteCount đủ lớn đều
 *     dùng được nhờ [Bitmap.reconfigure] (API 19+). Ảnh dọc/ngang, 4:3/16:9 đều dùng chung
 *     được => tỉ lệ dùng lại cao hơn nhiều so với khóa (w, h).
 *  2. Dùng được cho cả Bitmap TRUNG GIAN khi giải mã (BitmapFactory.Options.inBitmap), là chỗ
 *     tốn bộ nhớ nhất của E1 (ảnh giải mã inSampleSize hoặc ảnh đầy đủ của Baseline).
 *  3. Giới hạn theo TỔNG BYTE ([maxBytes]) và số lượng ([maxCount]); vượt thì đẩy Bitmap
 *     cũ nhất ra và recycle() ngay để trả bộ nhớ native, giữ peak memory có trần.
 *  4. Chống lãng phí: không đưa một Bitmap 48 MB cho yêu cầu 3 MB (giới hạn [MAX_WASTE_FACTOR]).
 *  5. Chặn trả 2 lần, đếm leak, hit/miss/evict.
 *
 * Số Bitmap rảnh thường chỉ vài chục nên dùng danh sách + khóa (synchronized) và quét tuyến tính
 * là đủ nhanh (rẻ hơn nhiều so với một lần giải mã ảnh), mã dễ đọc và dễ review.
 *
 * Bitmap lấy từ pool CHỨA DỮ LIỆU CŨ: người dùng phải ghi đè toàn bộ điểm ảnh
 * (giải mã inBitmap hoặc vẽ với PorterDuff.Mode.SRC đều ghi đè hết).
 */
class BitmapReusePool(
    val enabled: Boolean,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val maxCount: Int = DEFAULT_MAX_COUNT
) {

    private val lock = Any()

    /** Bitmap rảnh, cũ nhất ở đầu danh sách. */
    private val idle = ArrayList<Bitmap>()

    /** Tập Bitmap đang rảnh, để phát hiện trả 2 lần trong O(1). */
    private val idleSet: MutableMap<Bitmap, Boolean> = IdentityHashMap()

    private var idleBytes = 0L
    private var peakIdleBytes = 0L
    private var hits = 0L
    private var misses = 0L
    private var evictions = 0L
    private var reconfigures = 0L
    private var doubleReleases = 0L
    private var rejected = 0L

    private val tracker = LeakTracker("bitmap")

    /**
     * Lấy một Bitmap mutable [width] x [height] [config]. Nội dung không xác định.
     * Trả lại bằng [release].
     */
    fun obtain(width: Int, height: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap {
        require(width > 0 && height > 0) { "Kích thước không hợp lệ: ${width}x$height" }
        val bitmap = if (enabled) takeBestFit(width, height, config) else null
        val result = bitmap ?: run {
            synchronized(lock) { misses++ }
            Bitmap.createBitmap(width, height, config)
        }
        tracker.borrow(result)
        return result
    }

    /**
     * Lấy một Bitmap đủ chỗ cho ảnh [width] x [height] để dùng làm inBitmap, hoặc null nếu pool
     * không có sẵn (khi đó để BitmapFactory tự cấp phát, tránh cấp phát thừa một lần).
     */
    fun obtainForDecode(width: Int, height: Int): Bitmap? {
        if (!enabled) return null
        val bitmap = takeBestFit(width, height, Bitmap.Config.ARGB_8888)
        if (bitmap == null) {
            synchronized(lock) { misses++ }
            return null
        }
        tracker.borrow(bitmap)
        return bitmap
    }

    /**
     * Trả Bitmap về pool. Chấp nhận cả Bitmap không do pool cấp (ví dụ do decoder tạo) => pool
     * "nhận nuôi" để lần sau dùng lại. Bitmap immutable / đã recycle thì recycle và bỏ.
     */
    fun release(bitmap: Bitmap) {
        tracker.release(bitmap)
        if (bitmap.isRecycled) return

        val toRecycle = ArrayList<Bitmap>(2)
        synchronized(lock) {
            if (idleSet.containsKey(bitmap)) {
                // Trả 2 lần: KHÔNG thêm lại, nếu không 2 luồng sẽ dùng chung 1 Bitmap
                doubleReleases++
                return
            }
            val bytes = bitmap.allocationByteCount.toLong()
            if (!enabled || !bitmap.isMutable || bytes > maxBytes) {
                rejected++
                toRecycle.add(bitmap)
            } else {
                idle.add(bitmap)
                idleSet[bitmap] = true
                idleBytes += bytes
                // Đẩy Bitmap cũ nhất ra tới khi về trong giới hạn
                while (idleBytes > maxBytes || idle.size > maxCount) {
                    val old = idle.removeAt(0)
                    idleSet.remove(old)
                    idleBytes -= old.allocationByteCount.toLong()
                    evictions++
                    toRecycle.add(old)
                }
                if (idleBytes > peakIdleBytes) peakIdleBytes = idleBytes
            }
        }
        // Bitmap bị từ chối / bị đẩy ra: chỉ pipeline đang giữ nó (và vừa trả lại) nên recycle
        // ngay để trả bộ nhớ native, không chờ GC.
        toRecycle.forEach { it.recycle() }
    }

    /** Recycle mọi Bitmap rảnh. Trả về số Bitmap còn đang bị mượn (leak nếu > 0 sau batch). */
    fun clear(): Int {
        val all: List<Bitmap>
        synchronized(lock) {
            all = ArrayList(idle)
            idle.clear()
            idleSet.clear()
            idleBytes = 0
        }
        all.forEach { it.recycle() }
        return tracker.outstanding
    }

    val outstanding: Int get() = tracker.outstanding

    fun stats(): PoolStats = synchronized(lock) {
        PoolStats(
            name = "Bitmap pool",
            enabled = enabled,
            hits = hits,
            misses = misses,
            evictions = evictions,
            idleBytes = idleBytes,
            peakIdleBytes = peakIdleBytes,
            outstanding = tracker.outstanding,
            doubleReleases = doubleReleases,
            extra = "reconfigure $reconfigures, không nhận $rejected"
        )
    }

    /** Lấy Bitmap rảnh nhỏ nhất mà vẫn đủ chỗ, rồi reconfigure về đúng kích thước. */
    private fun takeBestFit(width: Int, height: Int, config: Bitmap.Config): Bitmap? {
        val needed = width.toLong() * height * bytesPerPixel(config)
        synchronized(lock) {
            var bestIndex = -1
            var bestBytes = Long.MAX_VALUE
            for (i in idle.indices) {
                val bytes = idle[i].allocationByteCount.toLong()
                if (bytes >= needed && bytes <= needed * MAX_WASTE_FACTOR && bytes < bestBytes) {
                    bestIndex = i
                    bestBytes = bytes
                    if (bytes == needed) break
                }
            }
            if (bestIndex < 0) return null

            val bitmap = idle.removeAt(bestIndex)
            idleSet.remove(bitmap)
            idleBytes -= bestBytes
            val sameShape = bitmap.width == width && bitmap.height == height && bitmap.config == config
            if (!sameShape) {
                try {
                    bitmap.reconfigure(width, height, config)
                    reconfigures++
                } catch (e: IllegalArgumentException) {
                    // Không reconfigure được (hiếm): bỏ Bitmap này, coi như miss
                    evictions++
                    bitmap.recycle()
                    return null
                }
            }
            hits++
            return bitmap
        }
    }

    companion object {
        /** 64 MB: đủ giữ vài ảnh trung gian 12 MP (48 MB) hoặc ~20 ảnh 1024px (3 MB). */
        const val DEFAULT_MAX_BYTES = 64L * 1024 * 1024
        const val DEFAULT_MAX_COUNT = 32

        /** Không dùng Bitmap lớn hơn 4 lần nhu cầu. */
        const val MAX_WASTE_FACTOR = 4

        fun bytesPerPixel(config: Bitmap.Config?): Int = when (config) {
            Bitmap.Config.ALPHA_8 -> 1
            Bitmap.Config.RGB_565, Bitmap.Config.ARGB_4444 -> 2
            Bitmap.Config.RGBA_F16 -> 8
            else -> 4
        }
    }
}
