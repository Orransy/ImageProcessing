package com.example.imageprocessinglab.benchmark

import android.content.Context
import android.os.Build
import com.example.imageprocessinglab.processing.ImageStore
import com.example.imageprocessinglab.processing.NativeEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Điều phối thí nghiệm: mỗi thí nghiệm = danh sách "biến thể" cấu hình, chạy lần lượt
 * bằng [BenchmarkRunner], speedup tính so với biến thể ĐẦU TIÊN (baseline của thí nghiệm).
 *
 *  E1: Baseline vs inSampleSize vs setTargetSize        (1 luồng)
 *  E2: có/không Bitmap pool + Buffer pool               (1 và N luồng)
 *  E3: Tầng 2 (Kotlin/Skia): tuần tự (mốc) + Thread Pool / Coroutines / Pipeline × N = 2, 4, 8
 *  E4: Tầng 1 + 2: số luồng tốt nhất của E3 + inSampleSize + Bitmap/Buffer pool + Pipeline (Skia)
 *  E5: Skia vs C++ vs NEON (1 luồng, cùng ảnh)
 *  E6: JPEG vs WebP vs AVIF
 *  E7: mốc cơ bản vs cấu hình tốt nhất tổng hợp từ E1–E6
 *
 * Sau mỗi thí nghiệm: đọc lại thư mục output để xác minh, ghi file CSV kết quả, và lưu cấu hình
 * tốt nhất vào [BestSettings] cho E4/E7.
 */
class BenchmarkController(context: Context) {

    interface Listener {
        fun onLog(message: String)
        fun onProgress(run: Int, runs: Int, done: Int, total: Int, label: String)
    }

    data class Outcome(
        val experiment: String,
        val results: List<BenchmarkResult>,
        /** Biến thể có throughput cao nhất. */
        val best: BenchmarkResult,
        /** Mô tả nguồn ảnh vào (để hiện trên Dashboard). */
        val inputDescription: String,
        /** Mô tả thư mục ảnh ra (số file, dung lượng, đường dẫn). */
        val outputSummary: String,
        /** Đường dẫn file CSV kết quả, null nếu không ghi được. */
        val csvPath: String?,
        /** Tối đa 20 ảnh đầu tiên của lần chạy cuối (đọc lại từ thư mục output). */
        val previews: List<ImageStore.PreviewItem>,
        /** Tên lần chạy mà ảnh xem trước thuộc về. */
        val previewLabel: String
    )

    @Volatile
    private var cancelled = false

    val store = ImageStore(context.applicationContext)

    val bestSettings = BestSettings(context.applicationContext)

    private val runner = BenchmarkRunner(store) { cancelled }

    fun cancel() {
        cancelled = true
    }

    suspend fun runExperiment(
        experiment: String,
        base: BenchmarkConfig,
        listener: Listener
    ): Outcome {
        cancelled = false

        // E4: cố định cấu hình tối ưu tầng 1–2
        val effective = if (experiment == "E3" || experiment == "E4") base.copy(engine = "Skia") else base

        if (experiment == "E7") logBestForE7(listener)

        var variants = buildVariants(experiment, effective)

        // ---- engine native (C++ / NEON): cần thư viện image_optimizer
        val nativeVariant = variants.firstOrNull { it.engine != "Skia" }
        if (nativeVariant != null && !NativeEngine.available) {
            if (experiment == "E5") {
                val skipped = variants.filter { it.engine != "Skia" }.joinToString { it.engine }
                listener.onLog("Không nạp được thư viện native 'image_optimizer' -> bỏ qua: $skipped.")
                listener.onLog("Chi tiết: ${nativeLoadDetail()}")
                variants = variants.filter { it.engine == "Skia" }
            } else {
                throw IllegalStateException(
                    "Không nạp được thư viện native 'image_optimizer' nên không dùng được engine " +
                        "${nativeVariant.engine}.\n\nChi tiết: ${nativeLoadDetail()}\n\n" +
                        "Cách xử lý: chọn engine Skia trong Cài đặt, hoặc kiểm tra lại phần build native."
                )
            }
        }
        if (experiment == "E5" && base.decode == DecodeStrategy.TARGET_SIZE) {
            listener.onLog("E5: dùng inSampleSize thay cho setTargetSize (setTargetSize tự resize nên không qua engine).")
        }
        if (experiment == "E3") {
            listener.onLog("Lưu ý: Pipeline luôn dùng tối thiểu 3 luồng nên N=2 gần giống N=3.")
        }

        // ---- I/O: đọc danh sách ảnh nguồn
        val (sources, outputPath) = withContext(Dispatchers.IO) {
            store.loadSources(base.imageCount) to store.outputDir().absolutePath
        }
        val folderName = withContext(Dispatchers.IO) { store.sourceFolderName() } ?: "đã chọn"
        val repeatText = if (sources.uniqueCount < base.imageCount) {
            ", lặp lại để đủ ${base.imageCount}"
        } else {
            ""
        }
        val inputDescription =
            "Thư mục \"$folderName\": ${sources.uniqueCount} ảnh$repeatText"
        listener.onLog("Ảnh vào: $inputDescription")
        listener.onLog("Ảnh ra: $outputPath")

        // ---- chạy khởi động (không tính vào kết quả): JIT, page cache, để lần chạy đầu không bị thiệt
        listener.onLog("Chạy khởi động 8 ảnh (không tính vào kết quả)...")
        runner.run(
            experiment = experiment,
            config = effective.copy(
                label = "warm-up",
                execution = ExecutionModel.SEQUENTIAL,
                threads = 1,
                bitmapPool = false,
                bufferPool = false,
                engine = "Skia"
            ),
            sources = sources.uris.take(8),
            onProgress = { _, _ -> },
            onLog = { }
        )

        // ---- chạy lần lượt các biến thể
        val results = ArrayList<BenchmarkResult>()
        for ((index, config) in variants.withIndex()) {
            if (cancelled) break

            val run = index + 1
            val runs = variants.size
            listener.onLog("▶ [$run/$runs] ${config.label}")
            listener.onProgress(run, runs, 0, sources.uris.size, config.label)

            val raw = runner.run(
                experiment = experiment,
                config = config,
                sources = sources.uris,
                onProgress = { done, total ->
                    listener.onProgress(run, runs, done, total, config.label)
                },
                onLog = { listener.onLog(it) }
            )

            // Đọc lại thư mục output để xác minh file đã thực sự được ghi
            val output = withContext(Dispatchers.IO) { store.inspectOutput() }

            val baselineMs = results.firstOrNull()?.totalTimeMs ?: raw.totalTimeMs
            val result = raw.copy(
                speedup = baselineMs.toDouble() / raw.totalTimeMs,
                outputFiles = output.fileCount,
                outputDiskKb = output.totalBytes / 1024.0
            )
            results.add(result)

            listener.onLog(describe(result))
            listener.onLog(
                "  Đọc lại thư mục ra: ${output.fileCount} file, ${formatBytes(output.totalBytes)}"
            )
            if (output.fileCount != result.processed) {
                listener.onLog(
                    "  ⚠ Số file ghi ra (${output.fileCount}) khác số ảnh xử lý (${result.processed})."
                )
            }
        }

        if (results.isEmpty()) {
            throw IllegalStateException("Đã hủy trước khi có kết quả")
        }

        val best = results.reduce { a, b -> if (b.throughput > a.throughput) b else a }

        if (results.size > 1) {
            listener.onLog("=== TỔNG KẾT $experiment (tăng tốc so với '${results.first().label}') ===")
            results.forEach { r ->
                listener.onLog(
                    String.format(
                        Locale.US, "%s -> %.1f ảnh/giây, tăng tốc x%.2f", r.label, r.throughput, r.speedup
                    )
                )
            }
            listener.onLog("★ Tốt nhất: ${best.label}")
        }

        // ---- lưu cấu hình tốt nhất cho E4/E7 (chỉ khi chạy đủ, không bị hủy giữa chừng)
        if (!cancelled && results.size == variants.size) {
            recordBest(experiment, results)
            if (experiment != "E7") {
                listener.onLog("Đã lưu cấu hình tốt nhất: ${bestSettings.describe()}")
            }
        }

        // ---- file CSV kết quả
        val csvPath = try {
            withContext(Dispatchers.IO) {
                ResultExporter.write(store.resultsDir(), experiment, results).absolutePath
            }
        } catch (t: Throwable) {
            listener.onLog("Không ghi được file kết quả: ${t.message ?: t}")
            null
        }
        if (csvPath != null) listener.onLog("Đã lưu file kết quả: $csvPath")

        // ---- đọc lại tối đa 20 ảnh đầu để hiển thị xem trước
        val previews = try {
            withContext(Dispatchers.IO) { store.buildPreview(sources, 20) }
        } catch (t: Throwable) {
            listener.onLog("Không đọc được ảnh xem trước: ${t.message ?: t}")
            emptyList()
        }

        val last = results.last()
        val outputSummary = "${last.outputFiles} file, " +
            "${formatBytes((last.outputDiskKb * 1024).toLong())} tại $outputPath"

        return Outcome(
            experiment, results, best, inputDescription, outputSummary, csvPath,
            previews, last.label
        )
    }

    // ====================================================================
    //  Cấu hình tốt nhất (E4 dùng tầng 1–2, E7 dùng tất cả)
    // ====================================================================

    private fun logBestForE7(listener: Listener) {
        val s = bestSettings
        listener.onLog("E7 dùng cấu hình tốt nhất từ E1–E6: ${s.describe()}.")
        val missing = s.missing()
        if (missing.isNotEmpty()) {
            listener.onLog("Chưa chạy ${missing.joinToString(", ")} -> mục đó lấy theo Cài đặt.")
        }
    }

    /** Ghi lại lựa chọn tốt nhất (throughput cao nhất) của thí nghiệm vừa chạy. */
    private fun recordBest(experiment: String, results: List<BenchmarkResult>) {
        val s = bestSettings

        fun bestConfig(list: List<BenchmarkResult>): BenchmarkConfig? =
            list.maxByOrNull { it.throughput }?.config

        when (experiment) {
            "E1" -> bestConfig(results)?.let { s.decode = it.decode }

            "E2" -> {
                // So pool bật/tắt ở số luồng lớn nhất (đúng điều kiện dùng thật)
                val maxThreads = results.maxOf { it.config?.threads ?: 1 }
                bestConfig(results.filter { (it.config?.threads ?: 1) == maxThreads })?.let {
                    s.bitmapPool = it.bitmapPool
                    s.bufferPool = it.bufferPool
                }
            }

            "E3" -> bestConfig(
                results.filter { it.config?.execution != ExecutionModel.SEQUENTIAL }
            )?.let {
                s.execution = it.execution
                s.threads = it.threads
            }

            // E4 so sánh "chỉ Tầng 2" với "Tầng 1 + 2": lưu cấu hình thắng
            "E4" -> bestConfig(results)?.let {
                s.decode = it.decode
                s.bitmapPool = it.bitmapPool
                s.bufferPool = it.bufferPool
                s.execution = it.execution
                s.threads = it.threads
            }

            "E5" -> bestConfig(results)?.let { s.engine = it.engine }

            // AVIF đang dùng WebP thay thế nên không chọn làm "tốt nhất"
            "E6" -> bestConfig(results.filter { it.config?.format != "AVIF" })
                ?.let { s.format = it.format }
        }
    }

    // ====================================================================
    //  Tiện ích
    // ====================================================================

    private fun nativeLoadDetail(): String =
        "${NativeEngine.loadError ?: "không rõ"} | ABI của máy: " +
            Build.SUPPORTED_ABIS.joinToString()

    private fun formatBytes(bytes: Long): String =
        if (bytes >= 1024L * 1024L) {
            String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        } else {
            String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        }

    private fun describe(r: BenchmarkResult): String =
        String.format(
            Locale.US,
            "  %d ms | %.1f ảnh/giây | RAM đỉnh %.0f MB | GC %d | trung vị %.1f ms | tăng tốc x%.2f | %d luồng%s",
            r.totalTimeMs,
            r.throughput,
            r.peakMemoryMb,
            r.gcCount,
            r.medianLatencyMs,
            r.speedup,
            r.threadsUsed,
            if (r.failed > 0) " | lỗi ${r.failed}" else ""
        )

    // ====================================================================
    //  Danh sách biến thể cho từng thí nghiệm
    // ====================================================================

    private fun buildVariants(experiment: String, b: BenchmarkConfig): List<BenchmarkConfig> {
        val n = b.threads
        val parallel = if (b.execution == ExecutionModel.SEQUENTIAL) {
            ExecutionModel.THREAD_POOL
        } else {
            b.execution
        }

        return when (experiment) {

            "E1" -> DecodeStrategy.values().map {
                b.copy(
                    label = "Giải mã: ${it.label}",
                    decode = it,
                    threads = 1,
                    execution = ExecutionModel.SEQUENTIAL
                )
            }

            "E2" -> {
                val list = arrayListOf(
                    b.copy(
                        label = "Không pool · 1 luồng",
                        bitmapPool = false, bufferPool = false,
                        threads = 1, execution = ExecutionModel.SEQUENTIAL
                    ),
                    b.copy(
                        label = "Có pool · 1 luồng",
                        bitmapPool = true, bufferPool = true,
                        threads = 1, execution = ExecutionModel.SEQUENTIAL
                    )
                )
                if (n > 1) {
                    list.add(
                        b.copy(
                            label = "Không pool · $n luồng",
                            bitmapPool = false, bufferPool = false,
                            threads = n, execution = parallel
                        )
                    )
                    list.add(
                        b.copy(
                            label = "Có pool · $n luồng",
                            bitmapPool = true, bufferPool = true,
                            threads = n, execution = parallel
                        )
                    )
                }
                list
            }

            "E3" -> {
                // Tầng 2 thuần: Skia, giải mã đầy đủ, không pool; chỉ đổi mô hình và số luồng
                val tier2 = b.copy(
                    engine = "Skia",
                    decode = DecodeStrategy.BASELINE,
                    bitmapPool = false,
                    bufferPool = false
                )
                val list = arrayListOf(
                    tier2.copy(
                        label = "Tuần tự (mốc so sánh)",
                        execution = ExecutionModel.SEQUENTIAL, threads = 1
                    )
                )
                for (k in intArrayOf(2, 4, 8)) {
                    listOf(
                        ExecutionModel.THREAD_POOL,
                        ExecutionModel.COROUTINES,
                        ExecutionModel.PIPELINE
                    ).forEach {
                        list.add(tier2.copy(label = "${it.label} · N=$k", execution = it, threads = k))
                    }
                }
                list
            }

            "E4" -> {
                val s = bestSettings
                // Số luồng + mô hình tốt nhất của E3 (nếu chưa chạy E3 thì lấy theo Cài đặt)
                val n4 = s.threads ?: n
                val model3 = s.execution ?: parallel
                val tier2 = b.copy(
                    engine = "Skia",
                    decode = DecodeStrategy.BASELINE,
                    bitmapPool = false,
                    bufferPool = false,
                    execution = model3,
                    threads = n4
                )
                listOf(
                    tier2.copy(label = "Chỉ Tầng 2 · ${model3.label} · N=$n4"),
                    tier2.copy(
                        label = "Tầng 1+2 · Pipeline · N=$n4",
                        decode = DecodeStrategy.SAMPLE_SIZE,
                        bitmapPool = true,
                        bufferPool = true,
                        execution = ExecutionModel.PIPELINE
                    )
                )
            }

            "E5" -> listOf("Skia", "C++", "NEON").map {
                b.copy(
                    label = "Engine: $it",
                    engine = it,
                    threads = 1,
                    execution = ExecutionModel.SEQUENTIAL,
                    decode = if (b.decode == DecodeStrategy.TARGET_SIZE) {
                        DecodeStrategy.SAMPLE_SIZE
                    } else {
                        b.decode
                    }
                )
            }

            "E6" -> listOf("JPEG", "WebP", "AVIF").map {
                b.copy(label = "Định dạng: $it", format = it)
            }

            "E7" -> {
                val s = bestSettings
                listOf(
                    b.copy(
                        label = "Mốc cơ bản",
                        execution = ExecutionModel.SEQUENTIAL, threads = 1,
                        decode = DecodeStrategy.BASELINE,
                        bitmapPool = false, bufferPool = false,
                        engine = "Skia", format = "JPEG"
                    ),
                    b.copy(
                        label = "Cấu hình tốt nhất",
                        decode = s.decode ?: b.decode,
                        bitmapPool = s.bitmapPool ?: b.bitmapPool,
                        bufferPool = s.bufferPool ?: b.bufferPool,
                        execution = s.execution ?: b.execution,
                        threads = s.threads ?: b.threads,
                        engine = s.engine ?: b.engine,
                        format = s.format ?: b.format
                    )
                )
            }

            else -> listOf(b)
        }
    }
}
