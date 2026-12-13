package id.zerocache.data

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Satu kelompok file yang isinya PERSIS sama. [keep] = yang disimpan (tertua), [duplicates] = yang boleh dihapus. */
data class DuplicateGroup(val keep: File, val duplicates: List<File>) {
    val wastedBytes get() = duplicates.sumOf { it.length() }
}

/**
 * Pencari duplikat persis (bukan "mirip"):
 * 1) kelompokkan menurut ukuran byte, 2) SHA-256 64 KB pertama, 3) SHA-256 seluruh isi,
 * 4) bandingkan byte demi byte dengan file yang disimpan. Hanya lolos keempatnya yang dianggap duplikat.
 */
class Deduplicator(private val exclusions: Exclusions) {

    companion object {
        val MEDIA_EXT = setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "dng", "mp4", "mov", "3gp", "mkv", "webm")
    }

    suspend fun scan(mediaOnly: Boolean, minBytes: Long = 1, onProgress: (String) -> Unit = {}): List<DuplicateGroup> =
        withContext(Dispatchers.IO) {
            val root = Environment.getExternalStorageDirectory()
            val excluded = exclusions.matcher()
            val job = coroutineContext[Job]
            val bySize = HashMap<Long, MutableList<File>>()
            var count = 0
            root.walkTopDown()
                .onEnter { d -> !(d.parentFile == root && d.name == "Android") && !d.name.startsWith(".") && !excluded(d) }
                .filter { it.isFile && it.length() >= minBytes && !excluded(it) }
                .filter { !mediaOnly || it.extension.lowercase() in MEDIA_EXT }
                .forEach { f ->
                    job?.ensureActive()
                    bySize.getOrPut(f.length()) { ArrayList() } += f
                    if (++count % 500 == 0) onProgress("Memindai… $count file")
                }

            val groups = ArrayList<DuplicateGroup>()
            var compared = 0
            for (same in bySize.values) {
                if (same.size < 2) continue
                coroutineContext.ensureActive()
                val byHead = same.groupBy { sha256(it, limit = 64 * 1024) }.filterKeys { it != null }.values.filter { it.size > 1 }
                for (candidates in byHead) {
                    val byFull = candidates.groupBy { sha256(it) }.filterKeys { it != null }.values.filter { it.size > 1 }
                    for (g in byFull) {
                        val keep = g.minBy { it.lastModified() }
                        val dups = g.filter { it != keep && identical(keep, it) }
                        if (dups.isNotEmpty()) groups += DuplicateGroup(keep, dups)
                    }
                    compared += candidates.size
                    onProgress("Membandingkan isi file… $compared")
                }
            }
            groups.sortedByDescending { it.wastedBytes }
        }

    private fun sha256(f: File, limit: Long = Long.MAX_VALUE): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 16).use { input ->
            val buf = ByteArray(1 shl 16)
            var left = limit
            while (left > 0) {
                val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (r <= 0) break
                md.update(buf, 0, r); left -= r
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun identical(a: File, b: File): Boolean = runCatching {
        if (a.length() != b.length()) return false
        a.inputStream().buffered(1 shl 16).use { x ->
            b.inputStream().buffered(1 shl 16).use { y ->
                val p = ByteArray(1 shl 16); val q = ByteArray(1 shl 16)
                while (true) {
                    val n = x.readFully(p); val m = y.readFully(q)
                    if (n != m) return false
                    if (n == 0) return true
                    for (i in 0 until n) if (p[i] != q[i]) return false
                }
                @Suppress("UNREACHABLE_CODE") true
            }
        }
    }.getOrDefault(false)

    private fun java.io.InputStream.readFully(buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) { val r = read(buf, total, buf.size - total); if (r <= 0) break; total += r }
        return total
    }
}
