package com.example.imageprocessinglab.benchmark

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ghi kết quả một thí nghiệm ra file CSV (mở được bằng Excel / Google Sheets). */
object ResultExporter {

    private val HEADER = listOf(
        "Thí nghiệm", "Lần chạy", "Số luồng", "Mô hình thực thi", "Cách giải mã", "Engine",
        "Định dạng", "Chất lượng nén", "Bitmap Pool", "Buffer Pool",
        "Số ảnh xử lý", "Số ảnh lỗi", "Tổng thời gian (ms)", "Thông lượng (ảnh/giây)",
        "RAM đỉnh (MB)", "Số lần GC", "Độ trễ trung vị (ms)", "Độ trễ P95 (ms)",
        "Dung lượng ra (KB)", "Số file ghi ra", "Dung lượng trên đĩa (KB)",
        "PSNR (dB)", "SSIM", "Tăng tốc (x)"
    )

    /** Ghi file vào [dir], trả về file đã ghi. */
    fun write(dir: File, experiment: String, results: List<BenchmarkResult>): File {
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "ketqua_${experiment}_$stamp.csv")
        file.writeText(toCsv(experiment, results), Charsets.UTF_8)
        return file
    }

    fun toCsv(experiment: String, results: List<BenchmarkResult>): String {
        val sb = StringBuilder()
        sb.append('﻿') // BOM để Excel đọc đúng tiếng Việt
        sb.append(HEADER.joinToString(",") { escape(it) }).append('\n')

        for (r in results) {
            val c = r.config
            val row = listOf(
                experiment,
                r.label,
                r.threadsUsed.toString(),
                c?.execution?.label ?: "",
                c?.decode?.label ?: "",
                c?.engine ?: "",
                c?.format ?: "",
                c?.quality?.toString() ?: "",
                onOff(c?.bitmapPool),
                onOff(c?.bufferPool),
                r.processed.toString(),
                r.failed.toString(),
                r.totalTimeMs.toString(),
                num(r.throughput, 2),
                num(r.peakMemoryMb, 1),
                r.gcCount.toString(),
                num(r.medianLatencyMs, 2),
                num(r.p95LatencyMs, 2),
                num(r.outputSizeKb, 1),
                r.outputFiles.toString(),
                num(r.outputDiskKb, 1),
                num(r.psnr, 2),
                num(r.ssim, 4),
                num(r.speedup, 2)
            )
            sb.append(row.joinToString(",") { escape(it) }).append('\n')
        }
        return sb.toString()
    }

    private fun onOff(v: Boolean?): String = when (v) {
        true -> "Bật"
        false -> "Tắt"
        null -> ""
    }

    private fun num(v: Double, digits: Int): String =
        String.format(Locale.US, "%.${digits}f", v)

    private fun escape(s: String): String =
        if (s.contains(',') || s.contains('"') || s.contains('\n')) {
            "\"" + s.replace("\"", "\"\"") + "\""
        } else {
            s
        }
}
