package com.example.imageprocessinglab.benchmark

import android.content.Context
import android.content.SharedPreferences

/**
 * Cấu hình TỐT NHẤT tìm được ở từng thí nghiệm (lưu lại, mở lại app vẫn còn):
 *   E1 -> cách giải mã        E2 -> Bitmap/Buffer Pool      E3 -> mô hình đa luồng
 *   E4 -> số luồng N          E5 -> engine                  E6 -> định dạng đầu ra
 * "Tối ưu tầng 1–2" của E4 = dùng kết quả tốt nhất của E1, E2 (tầng 1) và E3 (tầng 2).
 * E7 dùng toàn bộ cấu hình tốt nhất này để so với mốc cơ bản.
 */
class BestSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("best_settings", Context.MODE_PRIVATE)

    var decode: DecodeStrategy?
        get() = prefs.getString(K_DECODE, null)
            ?.let { name -> DecodeStrategy.values().firstOrNull { it.name == name } }
        set(value) = save(K_DECODE, value?.name)

    var execution: ExecutionModel?
        get() = prefs.getString(K_EXECUTION, null)
            ?.let { name -> ExecutionModel.values().firstOrNull { it.name == name } }
        set(value) = save(K_EXECUTION, value?.name)

    var bitmapPool: Boolean?
        get() = if (prefs.contains(K_BITMAP_POOL)) prefs.getBoolean(K_BITMAP_POOL, false) else null
        set(value) = save(K_BITMAP_POOL, value)

    var bufferPool: Boolean?
        get() = if (prefs.contains(K_BUFFER_POOL)) prefs.getBoolean(K_BUFFER_POOL, false) else null
        set(value) = save(K_BUFFER_POOL, value)

    var threads: Int?
        get() = if (prefs.contains(K_THREADS)) prefs.getInt(K_THREADS, 1) else null
        set(value) = save(K_THREADS, value)

    var engine: String?
        get() = prefs.getString(K_ENGINE, null)
        set(value) = save(K_ENGINE, value)

    var format: String?
        get() = prefs.getString(K_FORMAT, null)
        set(value) = save(K_FORMAT, value)

    /** Các thí nghiệm chưa chạy (nên chạy trước khi dùng E4 / E7). */
    fun missing(): List<String> {
        val list = ArrayList<String>()
        if (decode == null) list.add("E1")
        if (bitmapPool == null || bufferPool == null) list.add("E2")
        if (execution == null) list.add("E3")
        if (threads == null) list.add("E4")
        if (engine == null) list.add("E5")
        if (format == null) list.add("E6")
        return list
    }

    fun describe(): String {
        fun onOff(v: Boolean?) = when (v) {
            true -> "bật"
            false -> "tắt"
            null -> "chưa có"
        }
        return "giải mã=${decode?.label ?: "chưa có"}, " +
            "Bitmap Pool=${onOff(bitmapPool)}, Buffer Pool=${onOff(bufferPool)}, " +
            "mô hình=${execution?.label ?: "chưa có"}, " +
            "N=${threads ?: "chưa có"}, " +
            "engine=${engine ?: "chưa có"}, " +
            "định dạng=${format ?: "chưa có"}"
    }

    private fun save(key: String, value: Any?) {
        val editor = prefs.edit()
        when (value) {
            null -> editor.remove(key)
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
        }
        editor.apply()
    }

    private companion object {
        const val K_DECODE = "decode"
        const val K_EXECUTION = "execution"
        const val K_BITMAP_POOL = "bitmap_pool"
        const val K_BUFFER_POOL = "buffer_pool"
        const val K_THREADS = "threads"
        const val K_ENGINE = "engine"
        const val K_FORMAT = "format"
    }
}
