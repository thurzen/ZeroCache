package id.zerocache.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class Release(val version: String, val notes: String, val apkUrl: String, val apkBytes: Long)

/**
 * Satu-satunya kode yang memakai internet di ZeroCache, dan hanya jalan saat user menekan "Cek update".
 * Tidak ada pengecekan di latar belakang, tidak ada data HP yang dikirim: hanya GET ke API rilis GitHub
 * publik dan download APK dari situ.
 */
object Updater {
    private const val API = "https://api.github.com/repos/thurzen/ZeroCache/releases/latest"

    suspend fun latest(): Release = withContext(Dispatchers.IO) {
        val json = JSONObject(get(API).inputStream.bufferedReader().use { it.readText() })
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name").endsWith(".apk") } ?: error("Rilis terbaru tidak berisi APK")
        Release(
            version = json.getString("tag_name").removePrefix("v"),
            notes = json.optString("body"),
            apkUrl = apk.getString("browser_download_url"),
            apkBytes = apk.optLong("size"),
        )
    }

    /** true kalau [remote] lebih baru dari [local], dibandingkan per angka (1.10 > 1.9). */
    fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split('.').map { it.toIntOrNull() ?: 0 }
        val l = local.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    suspend fun download(context: Context, release: Release, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "ZeroCache-${release.version}.apk")
        val conn = get(release.apkUrl)
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkBytes
        conn.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf); if (n < 0) break
                    o.write(buf, 0, n); done += n
                    if (total > 0) onProgress(done.toFloat() / total)
                }
            }
        }
        out
    }

    /** Buka penginstal sistem; user tetap menekan "Update" sendiri. */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    private fun get(url: String): HttpURLConnection {
        var u = URL(url)
        repeat(5) {
            val c = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "ZeroCache-Updater")
            }
            when (c.responseCode) {
                in 200..299 -> return c
                in 300..399 -> { u = URL(u, c.getHeaderField("Location")); c.disconnect() }
                else -> { val code = c.responseCode; c.disconnect(); error("Server membalas HTTP $code") }
            }
        }
        error("Terlalu banyak redirect")
    }
}
