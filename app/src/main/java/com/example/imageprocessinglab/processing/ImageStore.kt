package com.example.imageprocessinglab.processing

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/** Không có ảnh nào để xử lý (chưa cấp quyền hoặc bộ nhớ máy không có ảnh). */
class NoImagesException(message: String) : Exception(message)

/**
 * Module I/O của benchmark:
 *  - ĐỌC: lấy danh sách 100–1000 ảnh thật từ bộ nhớ máy (MediaStore). Nếu máy có ít ảnh hơn
 *    số lượng yêu cầu thì lặp lại danh sách cho đủ. Nếu không có ảnh thì báo lỗi
 *    [NoImagesException], KHÔNG dùng dữ liệu giả.
 *  - GHI: ảnh đã xử lý được ghi vào thư mục output của app (bench_out).
 */
class ImageStore(context: Context) {

    private val context: Context = context.applicationContext

    /** Tập nguồn ảnh cho một lần chạy. */
    data class SourceSet(
        val uris: List<Uri>,
        /** Số ảnh thật tìm thấy (có thể ít hơn uris.size nếu phải lặp lại). */
        val uniqueCount: Int
    )

    // ------------------------------------------------------------------ permission

    fun requiredPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, requiredPermission()) ==
            PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ read

    /**
     * Trả về đúng [count] Uri (lặp lại nếu nguồn ít hơn).
     * Ném [NoImagesException] nếu không tìm thấy ảnh nào. Gọi trên luồng nền.
     */
    fun loadSources(count: Int): SourceSet {
        val images = queryGallery(count)

        if (images.isEmpty()) {
            throw NoImagesException(
                if (!hasPermission()) {
                    "Ứng dụng chưa được cấp quyền đọc ảnh nên không có ảnh để xử lý.\n\n" +
                        "Hãy vào Cài đặt của máy > Ứng dụng > cấp quyền truy cập ảnh, rồi thử lại."
                } else {
                    "Không có ảnh nào trong bộ nhớ máy (JPEG, PNG hoặc WebP) để xử lý.\n\n" +
                        "Hãy thêm ảnh vào thư viện ảnh của máy rồi thử lại."
                }
            )
        }

        return SourceSet(List(count) { images[it % images.size] }, images.size)
    }

    fun open(uri: Uri): InputStream =
        context.contentResolver.openInputStream(uri)
            ?: throw FileNotFoundException(uri.toString())

    private fun queryGallery(limit: Int): List<Uri> {
        val result = ArrayList<Uri>(limit)
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Images.Media._ID)
        val selection = "${MediaStore.Images.Media.MIME_TYPE} IN (?,?,?)"
        val args = arrayOf("image/jpeg", "image/png", "image/webp")
        val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        try {
            context.contentResolver.query(collection, projection, selection, args, sort)?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (result.size < limit && c.moveToNext()) {
                    result.add(ContentUris.withAppendedId(collection, c.getLong(idCol)))
                }
            }
        } catch (e: SecurityException) {
            // Không có quyền -> coi như không có ảnh (loadSources sẽ báo lỗi rõ ràng)
        }
        return result
    }

    // ------------------------------------------------------------------ write

    fun outputDir(): File {
        val root = context.getExternalFilesDir(null) ?: context.filesDir
        return File(root, "bench_out").apply { mkdirs() }
    }

    /** Thông tin thư mục output đọc lại từ đĩa. */
    data class OutputInfo(val path: String, val fileCount: Int, val totalBytes: Long)

    /** Đọc lại thư mục output: có bao nhiêu file và tổng dung lượng thật trên đĩa. */
    fun inspectOutput(): OutputInfo {
        val dir = outputDir()
        val files = dir.listFiles()?.filter { it.isFile } ?: emptyList()
        return OutputInfo(dir.absolutePath, files.size, files.sumOf { it.length() })
    }

    /** Thư mục chứa các file kết quả CSV (không bị xóa giữa các lần chạy). */
    fun resultsDir(): File {
        val root = context.getExternalFilesDir(null) ?: context.filesDir
        return File(root, "bench_results").apply { mkdirs() }
    }

    /** Xóa toàn bộ ảnh output của lần chạy trước. Trả về số file đã xóa. */
    fun clearOutput(): Int {
        var deleted = 0
        outputDir().listFiles()?.forEach {
            if (it.delete()) deleted++
        }
        return deleted
    }
}
