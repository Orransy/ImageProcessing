package com.example.imageprocessinglab.processing

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Locale

/** Không có ảnh nào để xử lý (chưa chọn thư mục, mất quyền truy cập hoặc thư mục không có ảnh). */
class NoImagesException(message: String) : Exception(message)

/**
 * Module I/O của benchmark:
 *  - ĐỌC: người dùng chọn một THƯ MỤC ẢNH NGUỒN (Storage Access Framework, không cần cấp quyền
 *    đọc toàn bộ ảnh). App lấy tối đa 100-1000 ảnh JPEG/PNG/WebP trong thư mục đó (kể cả thư mục
 *    con). Nếu thư mục có ít ảnh hơn số lượng yêu cầu thì lặp lại danh sách cho đủ.
 *    Không có ảnh thì báo [NoImagesException], KHÔNG dùng dữ liệu giả.
 *  - GHI: ảnh đã xử lý được ghi vào thư mục output của app (bench_out).
 */
class ImageStore(context: Context) {

    private val context: Context = context.applicationContext

    private val prefs = this.context.getSharedPreferences("image_store", Context.MODE_PRIVATE)

    /** Tập nguồn ảnh cho một lần chạy. */
    data class SourceSet(
        val uris: List<Uri>,
        /** Tên file ảnh gốc, song song với [uris]. */
        val names: List<String>,
        /** Số ảnh thật tìm thấy (có thể ít hơn uris.size nếu phải lặp lại). */
        val uniqueCount: Int
    )

    /** Một ảnh để hiển thị trong danh sách xem trước sau khi chạy. */
    data class PreviewItem(
        val index: Int,
        val sourceName: String,
        val sourceWidth: Int,
        val sourceHeight: Int,
        val sourceKb: Double,
        val outputPath: String,
        val outputWidth: Int,
        val outputHeight: Int,
        val outputKb: Double,
        val format: String
    ) {
        /** Bộ nhớ RAM khi giải mã ảnh ra thành Bitmap ARGB_8888 (4 byte/điểm ảnh). */
        val ramMb: Double get() = outputWidth.toDouble() * outputHeight * 4 / (1024.0 * 1024.0)

        /** Phần trăm dung lượng giảm so với ảnh gốc (0 nếu không biết dung lượng gốc). */
        val reducedPercent: Int
            get() = if (sourceKb > 0) ((1 - outputKb / sourceKb) * 100).toInt() else 0
    }

    // ------------------------------------------------------------------ thư mục nguồn

    /** Thư mục ảnh nguồn đã chọn (null nếu chưa chọn). */
    fun sourceFolder(): Uri? = prefs.getString(KEY_FOLDER, null)?.let { Uri.parse(it) }

    fun setSourceFolder(uri: Uri) {
        prefs.edit().putString(KEY_FOLDER, uri.toString()).apply()
    }

    /** Tên thư mục để hiển thị cho người dùng. */
    fun sourceFolderName(): String? {
        val tree = sourceFolder() ?: return null
        return try {
            val doc = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree)
            )
            context.contentResolver.query(
                doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Exception) {
            null
        } ?: tree.lastPathSegment
    }

    // ------------------------------------------------------------------ đọc

    /**
     * Trả về đúng [count] Uri (lặp lại nếu nguồn ít hơn).
     * Ném [NoImagesException] nếu chưa chọn thư mục hoặc không có ảnh. Gọi trên luồng nền.
     */
    fun loadSources(count: Int): SourceSet {
        val tree = sourceFolder() ?: throw NoImagesException(
            "Chưa chọn thư mục ảnh nguồn.\n\nHãy bấm \"Chọn thư mục ảnh\" và chọn thư mục " +
                "chứa ảnh cần xử lý."
        )

        val found = try {
            listImages(tree, count)
        } catch (e: SecurityException) {
            throw NoImagesException(
                "Ứng dụng không còn quyền đọc thư mục ảnh đã chọn.\n\n" +
                    "Hãy bấm \"Chọn thư mục ảnh\" và chọn lại thư mục."
            )
        } catch (e: IllegalArgumentException) {
            throw NoImagesException(
                "Không mở được thư mục ảnh đã chọn (có thể đã bị xóa hoặc di chuyển).\n\n" +
                    "Hãy chọn lại thư mục."
            )
        }

        if (found.isEmpty()) {
            throw NoImagesException(
                "Thư mục \"${sourceFolderName() ?: "đã chọn"}\" không có ảnh JPEG, PNG hoặc WebP nào.\n\n" +
                    "Hãy chép ảnh vào thư mục đó hoặc chọn thư mục khác."
            )
        }

        return SourceSet(
            uris = List(count) { found[it % found.size].first },
            names = List(count) { found[it % found.size].second },
            uniqueCount = found.size
        )
    }

    fun open(uri: Uri): InputStream =
        context.contentResolver.openInputStream(uri)
            ?: throw FileNotFoundException(uri.toString())

    /** Duyệt thư mục (kể cả thư mục con), lấy tối đa [limit] ảnh, sắp xếp theo tên file. */
    private fun listImages(tree: Uri, limit: Int): List<Pair<Uri, String>> {
        val result = ArrayList<Pair<Uri, String>>()
        val pending = ArrayDeque<String>()
        pending.add(DocumentsContract.getTreeDocumentId(tree))

        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val okTypes = setOf("image/jpeg", "image/png", "image/webp")

        while (pending.isNotEmpty() && result.size < limit) {
            val parentId = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            val files = ArrayList<Pair<Uri, String>>()

            context.contentResolver.query(children, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1) ?: id
                    val mime = c.getString(2) ?: ""
                    when {
                        mime == DocumentsContract.Document.MIME_TYPE_DIR -> pending.add(id)
                        mime in okTypes ->
                            files.add(DocumentsContract.buildDocumentUriUsingTree(tree, id) to name)
                    }
                }
            }

            files.sortBy { it.second.lowercase(Locale.ROOT) }
            for (f in files) {
                if (result.size >= limit) break
                result.add(f)
            }
        }
        return result
    }

    // ------------------------------------------------------------------ xem trước

    /**
     * Đọc lại các ảnh vừa ghi ra thư mục output và ghép với ảnh gốc: tối đa [limit] ảnh đầu tiên.
     * Gọi trên luồng nền.
     */
    fun buildPreview(sources: SourceSet, limit: Int = 20): List<PreviewItem> {
        val pattern = Regex("""img_(\d+)\.(\w+)""")

        val outputs = (outputDir().listFiles() ?: emptyArray())
            .mapNotNull { f ->
                val m = pattern.matchEntire(f.name) ?: return@mapNotNull null
                Triple(m.groupValues[1].toInt(), f, m.groupValues[2])
            }
            .filter { it.first < sources.uris.size }
            .sortedBy { it.first }
            .take(limit)

        return outputs.map { (index, file, ext) ->
            val outSize = boundsOf { BitmapFactory.decodeFile(file.absolutePath, it) }
            val srcSize = try {
                open(sources.uris[index]).use { stream ->
                    boundsOf { BitmapFactory.decodeStream(stream, null, it) }
                }
            } catch (e: Exception) {
                0 to 0
            }
            PreviewItem(
                index = index,
                sourceName = sources.names[index],
                sourceWidth = srcSize.first,
                sourceHeight = srcSize.second,
                sourceKb = sizeKb(sources.uris[index]),
                outputPath = file.absolutePath,
                outputWidth = outSize.first,
                outputHeight = outSize.second,
                outputKb = file.length() / 1024.0,
                format = ext.uppercase(Locale.ROOT)
            )
        }
    }

    /** Đọc kích thước ảnh mà không giải mã toàn bộ điểm ảnh. */
    private fun boundsOf(decode: (BitmapFactory.Options) -> Unit): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(opts)
        return opts.outWidth to opts.outHeight
    }

    private fun sizeKb(uri: Uri): Double = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) / 1024.0 else 0.0 }
            ?: 0.0
    } catch (e: Exception) {
        0.0
    }

    // ------------------------------------------------------------------ ghi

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

    private companion object {
        const val KEY_FOLDER = "source_folder"
    }
}
