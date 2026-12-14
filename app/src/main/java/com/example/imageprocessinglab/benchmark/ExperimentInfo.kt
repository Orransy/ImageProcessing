package com.example.imageprocessinglab.benchmark

/** Mô tả hiển thị cho người dùng khi bấm vào từng nút thí nghiệm E1–E7. */
data class ExperimentInfo(
    val id: String,
    val title: String,
    val description: String,
    /** Các tham số được giữ nguyên trong thí nghiệm. */
    val fixed: String,
    /** Tham số thay đổi giữa các lần chạy (cái đang được so sánh). */
    val varies: String,
    val mainOutputs: String
) {

    companion object {

        private val all = listOf(
            ExperimentInfo(
                id = "E1",
                title = "So sánh cách giải mã ảnh",
                description = "So sánh 3 cách giải mã: Baseline (giải mã đầy đủ rồi mới thu nhỏ), " +
                    "inSampleSize và setTargetSize (giải mã thẳng ở kích thước nhỏ). " +
                    "Kết quả tốt nhất được lưu lại để E4 và E7 dùng.",
                fixed = "1 luồng, chạy tuần tự. Các thông số khác (pool, engine, định dạng, chất lượng) theo Cài đặt.",
                varies = "Cách giải mã: Baseline, inSampleSize, setTargetSize (3 lần chạy).",
                mainOutputs = "Thời gian xử lý và bộ nhớ (RAM) sử dụng."
            ),
            ExperimentInfo(
                id = "E2",
                title = "Có / không dùng Bitmap Pool và Buffer Pool",
                description = "Pool giúp tái sử dụng bộ nhớ thay vì cấp phát mới cho mỗi ảnh, " +
                    "nhờ vậy ít phải dọn rác (GC) hơn. Chạy 4 lần: không pool và có pool, " +
                    "mỗi loại với 1 luồng và với N luồng.",
                fixed = "Cách giải mã, engine, định dạng, chất lượng theo Cài đặt. N là số luồng trong Cài đặt.",
                varies = "Bitmap Pool + Buffer Pool: tắt / bật. Số luồng: 1 / N.",
                mainOutputs = "Số lần GC (dọn rác) và bộ nhớ đỉnh."
            ),
            ExperimentInfo(
                id = "E3",
                title = "Tối ưu Tầng 2 – Đa luồng Kotlin/Skia",
                description = "Chạy song song trên nhiều luồng (N = 2, 4, 8) để khảo sát khả năng mở rộng " +
                    "theo số nhân CPU, chưa dùng C++. Mỗi N được thử với 3 mô hình: Thread Pool " +
                    "(ExecutorService), Kotlin Coroutines và Pipeline nhiều giai đoạn; có thêm 1 lần chạy " +
                    "tuần tự làm mốc. Cấu hình nhanh nhất (mô hình + số luồng) được lưu lại cho E4.",
                fixed = "Engine Skia, giải mã đầy đủ (Baseline), không dùng pool, cùng định dạng ảnh ra.",
                varies = "Mô hình thực thi (Thread Pool / Coroutines / Pipeline) × số luồng N = 2, 4, 8.",
                mainOutputs = "Thông lượng (ảnh/giây) và mức tăng tốc so với chạy tuần tự."
            ),
            ExperimentInfo(
                id = "E4",
                title = "Kết hợp tối ưu Tầng 1 + Tầng 2",
                description = "Chạy ở số luồng tối ưu từ E3, kết hợp trọn vẹn BitmapPool, inSampleSize " +
                    "và hàng đợi bất đồng bộ (Pipeline) trên nền Skia. So sánh với cấu hình chỉ tối ưu " +
                    "đa luồng của E3 để thấy phần cải thiện thêm từ Tầng 1. " +
                    "Nếu chưa chạy E3 thì dùng số luồng trong Cài đặt.",
                fixed = "Engine Skia, cùng số luồng N tốt nhất của E3.",
                varies = "Chỉ tối ưu Tầng 2 (kết quả tốt nhất E3) so với Tầng 1 + 2 " +
                    "(inSampleSize + Bitmap pool + Buffer pool + Pipeline).",
                mainOutputs = "Mức tăng tốc, bộ nhớ đỉnh và số lần GC."
            ),
            ExperimentInfo(
                id = "E5",
                title = "So sánh engine thu nhỏ ảnh",
                description = "So sánh 3 engine thu nhỏ ảnh: Skia (của Android), C++ thuần và NEON " +
                    "(tối ưu SIMD). Nếu không nạp được thư viện native thì chỉ chạy Skia " +
                    "và ghi chú trong nhật ký.",
                fixed = "Cùng bộ ảnh, 1 luồng, chạy tuần tự. Cách giải mã theo Cài đặt " +
                    "(setTargetSize được đổi thành inSampleSize vì tự resize nên không qua engine).",
                varies = "Engine: Skia, C++, NEON.",
                mainOutputs = "Thời gian trên mỗi ảnh (độ trễ trung vị) và chất lượng ảnh (PSNR/SSIM)."
            ),
            ExperimentInfo(
                id = "E6",
                title = "So sánh định dạng đầu ra",
                description = "So sánh JPEG, WebP và AVIF với cùng cấu hình. " +
                    "AVIF tạm dùng WebP thay thế vì Android chưa hỗ trợ nén AVIF.",
                fixed = "Số luồng, mô hình, giải mã, pool, engine, chất lượng theo Cài đặt.",
                varies = "Định dạng đầu ra: JPEG, WebP, AVIF.",
                mainOutputs = "Thông lượng, dung lượng file đầu ra và chất lượng (SSIM)."
            ),
            ExperimentInfo(
                id = "E7",
                title = "Cấu hình tốt nhất so với mốc cơ bản",
                description = "So sánh mốc cơ bản (tuần tự, 1 luồng, giải mã Baseline, không pool, " +
                    "engine Skia, JPEG) với cấu hình tốt nhất tổng hợp từ E1–E6: cách giải mã (E1), " +
                    "pool (E2), mô hình đa luồng (E3), số luồng (E4), engine (E5), định dạng (E6). " +
                    "Mục nào chưa chạy thì lấy theo Cài đặt và được ghi chú trong nhật ký.",
                fixed = "Toàn bộ ảnh và chất lượng nén.",
                varies = "Mốc cơ bản và cấu hình tốt nhất (2 lần chạy).",
                mainOutputs = "Mức tăng tốc tổng hợp và kết luận cấu hình nào tốt hơn."
            )
        )

        fun of(id: String): ExperimentInfo =
            all.firstOrNull { it.id == id } ?: ExperimentInfo(id, id, "", "", "", "")

        /** Giải thích các thông số trong thẻ KẾT QUẢ: (tên, ý nghĩa). */
        val METRICS: List<Pair<String, String>> = listOf(
            "Tổng thời gian" to
                "Thời gian chạy hết cả lô ảnh (ms). Không tính phần chạy khởi động và phần đo chất lượng.",
            "Thông lượng" to
                "Số ảnh xử lý được mỗi giây = số ảnh thành công / thời gian. Càng cao càng tốt.",
            "Bộ nhớ đỉnh" to
                "Mức RAM tăng cao nhất so với trước khi chạy (Java heap + bộ nhớ native chứa pixel ảnh).",
            "Số lần GC" to
                "Số lần hệ thống dọn rác bộ nhớ trong lúc chạy. Ít hơn nghĩa là ít bị giật hơn.",
            "Độ trễ trung vị / P95" to
                "Thời gian xử lý MỘT ảnh. Trung vị: một nửa số ảnh nhanh hơn mức này. " +
                "P95: 95% số ảnh nhanh hơn mức này. Với Pipeline, độ trễ gồm cả thời gian chờ giữa các tầng.",
            "Dung lượng đầu ra" to
                "Tổng dung lượng các file ảnh sau khi nén.",
            "PSNR / SSIM" to
                "Độ giống với ảnh gốc đã thu nhỏ (đo trên 3 ảnh mẫu). PSNR tính bằng dB, " +
                "càng cao càng giống. SSIM tối đa là 1, càng gần 1 càng giống.",
            "Tăng tốc" to
                "Thời gian của lần chạy mốc chia cho thời gian của lần chạy này. " +
                "Lớn hơn 1 là nhanh hơn mốc. Lần chạy mốc là lần đầu tiên của thí nghiệm."
        )
    }
}
