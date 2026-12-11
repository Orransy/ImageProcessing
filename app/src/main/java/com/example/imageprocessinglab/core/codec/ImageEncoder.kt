package com.example.imageprocessinglab.core.codec

import android.graphics.Bitmap
import java.io.File

/** Bộ mã hoá ảnh đầu ra (E6). Cài đặt phải an toàn khi nhiều luồng gọi cùng lúc. */
interface ImageEncoder {

    /** Cấu hình nén THỰC SỰ được dùng (có thể khác yêu cầu nếu phải thay thế định dạng). */
    val profile: CodecProfile

    /**
     * Nén [bitmap] và ghi ra [target]. Trả về số byte đã ghi.
     * [onTiming] nhận (ns nén, ns ghi file) để đo riêng từng phần.
     */
    fun encode(bitmap: Bitmap, target: File, onTiming: (encodeNs: Long, writeNs: Long) -> Unit): Long
}
