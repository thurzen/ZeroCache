package id.zerocache.data

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class FileCategory(val label: String, val ext: Set<String>) {
    IMAGE("Foto & gambar", setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp", "dng", "raw")),
    VIDEO("Video", setOf("mp4", "mkv", "mov", "3gp", "webm", "avi", "ts")),
    AUDIO("Audio & rekaman", setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr")),
    DOCUMENT("Dokumen", setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "epub")),
    APK("Installer APK", setOf("apk", "apks", "xapk")),
    ARCHIVE("Arsip", setOf("zip", "rar", "7z", "tar", "gz")),
    OTHER("Lainnya", emptySet());

    companion object {
        private val byExt = entries.flatMap { c -> c.ext.map { it to c } }.toMap()
        fun of(f: File) = byExt[f.extension.lowercase()] ?: OTHER
    }
}

data class FolderSize(val folder: File, val bytes: Long, val files: Int)
data class StorageAnalysis(val byCategory: Map<FileCategory, Long>, val topFolders: List<FolderSize>, val totalBytes: Long)

/** Peta pemakaian penyimpanan bersama: per jenis file dan folder terbesar (dua tingkat dari root). */
class StorageAnalyzer {
    suspend fun analyze(): StorageAnalysis = withContext(Dispatchers.IO) {
        val root = Environment.getExternalStorageDirectory()
        val cat = HashMap<FileCategory, Long>()
        val folders = HashMap<File, LongArray>()   // [bytes, files]
        root.walkTopDown()
            .onEnter { !(it.parentFile == root && it.name == "Android") }
            .filter { it.isFile }
            .forEach { f ->
                val len = f.length()
                cat.merge(FileCategory.of(f), len, Long::plus)
                // Folder tingkat 1 dan 2, mis. /DCIM dan /DCIM/Camera
                var p = f.parentFile
                while (p != null && p != root) {
                    val depth = p.absolutePath.removePrefix(root.absolutePath).count { it == '/' }
                    if (depth <= 2) folders.getOrPut(p) { LongArray(2) }.let { it[0] += len; it[1]++ }
                    p = p.parentFile
                }
            }
        StorageAnalysis(
            byCategory = cat.toList().sortedByDescending { it.second }.toMap(),
            topFolders = folders.map { (k, v) -> FolderSize(k, v[0], v[1].toInt()) }.sortedByDescending { it.bytes }.take(25),
            totalBytes = cat.values.sum(),
        )
    }
}
