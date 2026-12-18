package com.example.imageprocessinglab.core.decode

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.example.imageprocessinglab.NativeImageProcessor
import com.example.imageprocessinglab.processing.NativeEngine
import java.io.IOException

/**
 * Thu nhỏ [src] vào [dst] bằng engine đã chọn (Skia / C++ / NEON), cùng ngữ nghĩa với
 * ImageProcessor.scaleInto của main, nhưng tái sử dụng Canvas/Paint/Rect theo từng luồng
 * (main tạo mới Canvas + Paint + PorterDuffXfermode + 2 Rect cho MỖI ảnh => rác cho GC, E2).
 *
 * Phần engine native vẫn gọi đúng NativeImageProcessor.nativeResize của nhóm C++ (E5), không sửa.
 */
class Scaler(engine: String) {

    private val engineType: Int = when (engine) {
        "C++" -> NativeImageProcessor.ENGINE_CPP_PLAIN
        "NEON" -> NativeImageProcessor.ENGINE_NEON
        else -> NativeImageProcessor.ENGINE_SKIA
    }

    /** true nếu engine là Skia (khi đó tầng giải mã được phép tự thu nhỏ bằng inDensity). */
    val isSkia: Boolean get() = engineType == NativeImageProcessor.ENGINE_SKIA

    init {
        if (!isSkia && !NativeEngine.available) {
            throw IllegalStateException(
                "Không nạp được thư viện native 'image_optimizer' nên không dùng được engine $engine"
            )
        }
    }

    private class SkiaTools {
        val canvas = Canvas()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
        val srcRect = Rect()
        val dstRect = Rect()
    }

    private val tools = ThreadLocal.withInitial { SkiaTools() }

    fun scale(src: Bitmap, dst: Bitmap) {
        if (isSkia) {
            val t = tools.get()!!
            t.srcRect.set(0, 0, src.width, src.height)
            t.dstRect.set(0, 0, dst.width, dst.height)
            t.canvas.setBitmap(dst)
            try {
                t.canvas.drawBitmap(src, t.srcRect, t.dstRect, t.paint)
            } finally {
                // Không giữ tham chiếu tới dst (dst sẽ quay về pool / bị recycle)
                t.canvas.setBitmap(null)
            }
        } else {
            val code = NativeImageProcessor.nativeResize(src, dst, engineType)
            if (code != 0) throw IOException("nativeResize thất bại (mã lỗi $code)")
        }
    }
}
