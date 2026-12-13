package id.zerocache.data

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

data class StorageSummary(val totalBytes: Long, val freeBytes: Long) {
    val usedBytes get() = totalBytes - freeBytes
}

data class AppEntry(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val appBytes: Long,
    val dataBytes: Long,   // data tanpa cache
    val cacheBytes: Long,
) {
    val totalBytes get() = appBytes + dataBytes + cacheBytes
}

enum class JunkKind(val label: String) {
    CACHE_DIR("Folder .cache"), TEMP("File .tmp"), LOG("File log"), MEDIA_CACHE("Cache media (.exo)"),
    THUMBNAILS("Thumbnail"), EMPTY_DIR("Folder kosong"), RESIDUAL("Sisa app yang sudah di-uninstall"),
    APK_INSTALLED("Installer .apk (app sudah terpasang)"), TRASH("Isi tempat sampah")
}

data class JunkItem(val file: File, val bytes: Long, val kind: JunkKind)

private val PACKAGE_DIR = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+){2,}$")

class StorageScanner(private val context: Context) {

    private val pm: PackageManager = context.packageManager
    private val stats = context.getSystemService(StorageStatsManager::class.java)

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    fun summary(): StorageSummary = StorageSummary(
        totalBytes = stats.getTotalBytes(StorageManager.UUID_DEFAULT),
        freeBytes = stats.getFreeBytes(StorageManager.UUID_DEFAULT),
    )

    fun installedPackages(): Set<String> = pm.getInstalledApplications(0).mapTo(HashSet()) { it.packageName }

    /** Ukuran tiap aplikasi. Tanpa "Akses penggunaan", ukuran bernilai 0 dan hanya daftar aplikasinya yang muncul. */
    suspend fun scanApps(): List<AppEntry> = withContext(Dispatchers.IO) {
        val user = Process.myUserHandle()
        val canMeasure = hasUsageAccess()
        pm.getInstalledApplications(0)
            .filter { it.packageName != context.packageName }
            .map { ai ->
                coroutineContext.ensureActive()
                var app = 0L; var data = 0L; var cache = 0L
                if (canMeasure) runCatching {
                    val s = stats.queryStatsForPackage(ai.storageUuid, ai.packageName, user)
                    app = s.appBytes; cache = s.cacheBytes; data = (s.dataBytes - s.cacheBytes).coerceAtLeast(0)
                }
                AppEntry(
                    packageName = ai.packageName,
                    label = ai.loadLabel(pm).toString(),
                    isSystem = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                        ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0,
                    appBytes = app, dataBytes = data, cacheBytes = cache,
                )
            }
    }

    /**
     * Memindai /storage/emulated/0 untuk sampah yang aman dihapus.
     * Android/data dan Android/obb milik app lain biasanya tidak bisa dibaca di Android 11+ (dan pasti tidak di 13+),
     * jadi sisa folder di sana hanya ditemukan kalau sistem mengizinkan listFiles().
     */
    suspend fun scanJunk(onProgress: (Int) -> Unit = {}): List<JunkItem> = withContext(Dispatchers.IO) {
        val root = Environment.getExternalStorageDirectory()
        val installed = installedPackages()
        val out = ArrayList<JunkItem>()
        val excluded = Exclusions(context).matcher()
        var visited = 0
        val job = coroutineContext[Job]

        // 1) Sisa app yang sudah di-uninstall.
        for (area in listOf("data", "obb", "media")) {
            File(root, "Android/$area").listFiles()?.forEach { dir ->
                if (dir.isDirectory && dir.name.contains('.') && dir.name !in installed && !excluded(dir)) {
                    out += JunkItem(dir, sizeOf(dir), JunkKind.RESIDUAL)
                }
            }
        }

        // 2) Telusuri penyimpanan bersama, kecuali folder Android/.
        fun walk(dir: File, depth: Int): Boolean {   // return true kalau folder ini kosong (atau hanya berisi folder kosong)
            job?.ensureActive()
            val kids = dir.listFiles() ?: return false
            var empty = true
            for (f in kids) {
                if (++visited % 300 == 0) onProgress(visited)
                if (excluded(f)) { empty = false; continue }
                val name = f.name
                val lower = name.lowercase()
                if (f.isDirectory) {
                    if (depth == 0 && name == "Android") { empty = false; continue }
                    when {
                        // Folder bernama paket (mis. com.foo.bar) di root, padahal app-nya sudah tidak ada.
                        depth == 0 && PACKAGE_DIR.matches(name) && name !in installed -> { out += JunkItem(f, sizeOf(f), JunkKind.RESIDUAL); empty = false }
                        lower == ".trash" || lower == ".trashes" || lower == ".recycle" || lower == ".recyclebin" ->
                            { out += JunkItem(f, sizeOf(f), JunkKind.TRASH); empty = false }
                        lower == ".cache" -> { out += JunkItem(f, sizeOf(f), JunkKind.CACHE_DIR); empty = false }
                        lower == ".thumbnails" -> { out += JunkItem(f, sizeOf(f), JunkKind.THUMBNAILS); empty = false }
                        else -> {
                            val childEmpty = walk(f, depth + 1)
                            if (childEmpty && depth > 0) out += JunkItem(f, 0, JunkKind.EMPTY_DIR)
                            else if (!childEmpty) empty = false
                            if (childEmpty && depth == 0) empty = false   // folder standar di root tidak dihapus
                        }
                    }
                } else {
                    empty = false
                    val kind = when {
                        lower.endsWith(".tmp") || lower.endsWith(".temp") -> JunkKind.TEMP
                        lower.endsWith(".log") -> JunkKind.LOG
                        lower.endsWith(".exo") -> JunkKind.MEDIA_CACHE
                        lower.startsWith(".trashed-") -> JunkKind.TRASH
                        lower.endsWith(".apk") && isInstalledApk(f, installed) -> JunkKind.APK_INSTALLED
                        else -> null
                    }
                    if (kind != null) out += JunkItem(f, f.length(), kind)
                }
            }
            return empty
        }
        walk(root, 0)
        // Folder kosong bertingkat: cukup simpan yang paling luar.
        val emptyPaths = out.filter { it.kind == JunkKind.EMPTY_DIR }.map { it.file.absolutePath + "/" }
        out.removeAll { it.kind == JunkKind.EMPTY_DIR && emptyPaths.any { p -> it.file.absolutePath.startsWith(p) } }
        out.sortedByDescending { it.bytes }
    }

    /** Menghapus item sampah. Mengembalikan (jumlah file terhapus, byte dibebaskan). */
    suspend fun deleteJunk(items: List<JunkItem>, onEach: (Int, Long) -> Unit = { _, _ -> }): Pair<Int, Long> =
        withContext(Dispatchers.IO) {
            var files = 0; var bytes = 0L
            for (item in items) {
                coroutineContext.ensureActive()
                item.file.walkBottomUp().forEach { f ->
                    val isFile = f.isFile
                    val len = if (isFile) f.length() else 0L
                    if (f.delete() && isFile) { files++; bytes += len }
                }
                onEach(files, bytes)
            }
            files to bytes
        }

    /** True kalau file .apk ini adalah installer untuk app yang sudah terpasang dengan versi sama atau lebih baru. */
    private fun isInstalledApk(f: File, installed: Set<String>): Boolean {
        val info = runCatching { pm.getPackageArchiveInfo(f.absolutePath, 0) }.getOrNull() ?: return false
        if (info.packageName !in installed) return false
        val current = runCatching { pm.getPackageInfo(info.packageName, 0).longVersionCode }.getOrNull() ?: return false
        return current >= info.longVersionCode
    }

    private fun sizeOf(f: File): Long = if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}

fun Long.toReadableSize(): String {
    if (this < 1024) return "$this B"
    val units = listOf("KB", "MB", "GB", "TB")
    var v = this / 1024.0; var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return "%.1f %s".format(v, units[i])
}
