package id.zerocache.data

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class AppDetail(val entry: AppEntry, val installedAt: Long, val updatedAt: Long, val lastUsed: Long, val versionName: String?)

/** Kontrol aplikasi: detail, ekspor APK sebagai cadangan. */
class AppTools(private val context: Context) {
    private val pm = context.packageManager

    fun details(apps: List<AppEntry>, lastUsed: Map<String, Long>): List<AppDetail> = apps.mapNotNull { a ->
        val pi = runCatching { pm.getPackageInfo(a.packageName, 0) }.getOrNull() ?: return@mapNotNull null
        AppDetail(a, pi.firstInstallTime, pi.lastUpdateTime, lastUsed[a.packageName] ?: 0L, pi.versionName)
    }

    /** Salin base.apk (dan split APK kalau ada) ke Download/ZeroCache/. Mengembalikan file utama. */
    suspend fun exportApk(pkg: String, label: String): File? = withContext(Dispatchers.IO) {
        runCatching {
            val ai = pm.getApplicationInfo(pkg, 0)
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ZeroCache").apply { mkdirs() }
            val version = runCatching { pm.getPackageInfo(pkg, 0).versionName }.getOrNull() ?: "x"
            val safe = label.replace(Regex("[^A-Za-z0-9 ._-]"), "_")
            val main = File(dir, "${safe}_$version.apk")
            File(ai.sourceDir).copyTo(main, overwrite = true)
            ai.splitSourceDirs?.forEachIndexed { i, s -> File(s).copyTo(File(dir, "${safe}_${version}_split$i.apk"), overwrite = true) }
            main
        }.getOrNull()
    }
}
