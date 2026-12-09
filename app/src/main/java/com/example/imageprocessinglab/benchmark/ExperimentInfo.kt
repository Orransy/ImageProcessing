package com.example.imageprocessinglab.benchmark

/** Mô tả hiển thị cho người dùng khi bấm vào từng nút thí nghiệm E1–E7. */
data class ExperimentInfo(
    val id: String,
    val title: String,
    val description: String,
    val mainOutputs: String
) {

    companion object {

        private val all = listOf(
            ExperimentInfo(
                id = "E1",
                title = "So sánh cách giải mã ảnh",
                description = "So sánh 3 cách giải mã: Baseline (giải mã đầy đủ rồi mới thu nhỏ), " +
                        "inSampleSize và setTargetSize (giải mã thẳng ở kích thước nhỏ). " +
                        "Cố định 1 luồng để chỉ khác nhau ở cách giải mã.",
                mainOutputs = "Thời gian xử lý và bộ nhớ (RAM) sử dụng."
            ),
            ExperimentInfo(
                id = "E2",
                title = "Có / không dùng Bitmap Pool và Buffer Pool",
                description = "Chạy 4 lần: không dùng pool và có dùng pool, mỗi loại với 1 luồng " +
                        "và với N luồng (N là số luồng bạn đã chọn). Pool giúp tái sử dụng bộ nhớ " +
                        "thay vì cấp phát mới cho mỗi ảnh.",
                mainOutputs = "Số lần GC (dọn rác) và bộ nhớ đỉnh."
            ),
            ExperimentInfo(
                id = "E3",
                title = "So sánh 3 mô hình đa luồng",
                description = "Chạy tuần tự làm mốc, sau đó so sánh Thread Pool (ExecutorService), " +
                        "Kotlin Coroutines và Pipeline nhiều giai đoạn (đọc → giải mã → nén/ghi) " +
                        "với cùng N luồng.",
                mainOutputs = "Thông lượng (số ảnh xử lý mỗi giây)."
            ),
            ExperimentInfo(
                id = "E4",
                title = "Quét số luồng N = 1…8",
                description = "Chạy lần lượt với 1 đến 8 luồng bằng mô hình thực thi đang chọn " +
                        "(nếu đang chọn Tuần tự thì dùng Thread Pool) và tính mức tăng tốc so với 1 luồng.",
                mainOutputs = "Mức tăng tốc (speedup) và bộ nhớ đỉnh."
            ),
            ExperimentInfo(
                id = "E5",
                title = "So sánh engine thu nhỏ ảnh",
                description = "So sánh 3 engine thu nhỏ ảnh: Skia (của Android), C++ thuần và NEON " +
                        "(tối ưu SIMD). Cùng bộ ảnh, chạy 1 luồng. Nếu không nạp được thư viện native " +
                        "thì chỉ chạy Skia và ghi chú trong nhật ký.",
                mainOutputs = "Thời gian trên mỗi ảnh và chất lượng ảnh (PSNR/SSIM)."
            ),
            ExperimentInfo(
                id = "E6",
                title = "So sánh định dạng đầu ra",
                description = "So sánh JPEG, WebP và AVIF với cùng cấu hình. " +
                        "AVIF tạm dùng WebP thay thế vì Android chưa hỗ trợ nén AVIF.",
                mainOutputs = "Thông lượng, dung lượng file đầu ra và chất lượng (SSIM)."
            ),
            ExperimentInfo(
                id = "E7",
                title = "Cấu hình đã chọn so với mốc cơ bản",
                description = "So sánh mốc cơ bản (tuần tự, 1 luồng, giải mã Baseline, không dùng pool) " +
                        "với cấu hình bạn đang chọn trong phần Cài đặt.",
                mainOutputs = "Mức tăng tốc tổng hợp và kết luận cấu hình nào tốt hơn."
            )
        )

        fun of(id: String): ExperimentInfo =
            all.firstOrNull { it.id == id } ?: ExperimentInfo(id, id, "", "")
    }
}