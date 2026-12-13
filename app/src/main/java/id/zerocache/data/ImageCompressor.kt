package id.zerocache.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.coroutineContext

data class CompressResult(val files: Int, val savedBytes: Long, val skipped: Int)

/**
 * Kompres ulang foto JPEG di tempat (lossy, tidak bisa dibatalkan).
 * EXIF penting (tanggal, kamera, GPS, orientasi) disalin, tanggal file dipertahankan
 * supaya urutan galeri tidak berubah. Foto yang sudah pernah dikompres ditandai di EXIF
 * Software dan dilewati saat scan berikutnya.
 */
class ImageCompressor(private val exclusions: Exclusions) {

    companion object {
        const val MARK = "ZeroCache"
        private val EXIF_TAGS = arrayOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
            ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_ARTIST,
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_PROCESSING_METHOD,
        )
        /** Batas piksel decode supaya foto 100MP+ tidak bikin out-of-memory. */
        private const val MAX_PIXELS = 40_000_000L
        /** Hanya timpa kalau hasil minimal 10% lebih kecil. */
        private const val MIN_GAIN = 0.10
    }

    private val root = Environment.getExternalStorageDirectory()

    /** Cari JPEG ≥ minBytes di DCIM & Pictures (atau seluruh memori), lewati yang sudah dikompres. */
    suspend fun scan(everywhere: Boolean, minBytes: Long, onProgress: (String) -> Unit): List<File> =
        withContext(Dispatchers.IO) {
            val excluded = exclusions.matcher()
            val out = ArrayList<File>()
            val roots = if (everywhere) listOf(root) else listOf(
                File(root, Environment.DIRECTORY_DCIM), File(root, Environment.DIRECTORY_PICTURES),
            )
            val job = coroutineContext
            fun walk(dir: File) {
                job.ensureActive()
                if (excluded(dir)) return
                val kids = dir.listFiles() ?: return
                for (f in kids) {
                    if (f.name.startsWith(".")) continue
                    if (f.isDirectory) {
                        if (f.parentFile == root && f.name == "Android") continue
                        walk(f)
                    } else {
                        val n = f.name.lowercase()
                        if ((n.endsWith(".jpg") || n.endsWith(".jpeg")) && f.length() >= minBytes &&
                            !excluded(f) && !alreadyCompressed(f)
                        ) {
                            out += f
                            if (out.size % 25 == 0) onProgress("${out.size} foto ditemukan…")
                        }
                    }
                }
            }
            roots.filter { it.isDirectory }.forEach { walk(it) }
            out.sortedByDescending { it.length() }
        }

    private fun alreadyCompressed(f: File) =
        runCatching { ExifInterface(f.absolutePath).getAttribute(ExifInterface.TAG_SOFTWARE) == MARK }.getOrDefault(false)

    /** Kompres beberapa sampel ke memori untuk menebak total hemat tanpa menyentuh file. */
    suspend fun estimate(files: List<File>, quality: Int, maxSide: Int): Long = withContext(Dispatchers.IO) {
        if (files.isEmpty()) return@withContext 0L
        val step = (files.size / 6).coerceAtLeast(1)
        val sample = files.filterIndexed { i, _ -> i % step == 0 }.take(6)
        var before = 0L; var after = 0L
        for (f in sample) {
            coroutineContext.ensureActive()
            val bytes = encode(f, quality, maxSide) ?: continue
            val size = minOf(bytes.size.toLong(), f.length())
            before += f.length(); after += size
        }
        if (before == 0L) 0L else {
            val ratio = 1.0 - after.toDouble() / before
            if (ratio < MIN_GAIN) 0L else (files.sumOf { it.length() } * ratio).toLong()
        }
    }

    suspend fun compress(
        files: List<File>, quality: Int, maxSide: Int, onProgress: (Int, Int, Long) -> Unit,
    ): CompressResult = withContext(Dispatchers.IO) {
        var done = 0; var saved = 0L; var skipped = 0
        files.forEachIndexed { i, f ->
            coroutineContext.ensureActive()
            val gain = runCatching { compressOne(f, quality, maxSide) }.getOrDefault(-1L)
            if (gain > 0) { done++; saved += gain } else skipped++
            onProgress(i + 1, files.size, saved)
        }
        CompressResult(done, saved, skipped)
    }

    /** @return byte yang dihemat, atau ≤0 kalau dilewati. */
    private fun compressOne(f: File, quality: Int, maxSide: Int): Long {
        val oldLen = f.length()
        val modified = f.lastModified()
        val bytes = encode(f, quality, maxSide) ?: return -1
        if (bytes.size > oldLen * (1 - MIN_GAIN)) return 0

        val tmp = File(f.parentFile, ".zc-${f.name}")
        try {
            tmp.writeBytes(bytes)
            copyExif(f, tmp)
            // Pastikan hasil benar-benar bisa dibuka sebelum menimpa aslinya.
            val check = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.absolutePath, check)
            if (check.outWidth <= 0 || check.outHeight <= 0) return -1
            val newLen = tmp.length()
            if (!tmp.renameTo(f)) {
                // Sebagian vendor menolak rename-overwrite: hapus dulu lalu rename.
                if (!f.delete() || !tmp.renameTo(f)) return -1
            }
            f.setLastModified(modified)
            return oldLen - newLen
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun encode(f: File, quality: Int, maxSide: Int): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        val w = bounds.outWidth; val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null

        val longest = maxOf(w, h)
        var sample = 1
        if (maxSide > 0) while (longest / (sample * 2) >= maxSide) sample *= 2
        while (w.toLong() * h / (sample.toLong() * sample) > MAX_PIXELS) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var bmp = BitmapFactory.decodeFile(f.absolutePath, opts) ?: return null
        val cur = maxOf(bmp.width, bmp.height)
        if (maxSide in 1 until cur) {
            val scale = maxSide.toFloat() / cur
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1), true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        return try {
            ByteArrayOutputStream().use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, quality, out); out.toByteArray() }
        } finally {
            bmp.recycle()
        }
    }

    private fun copyExif(from: File, to: File) {
        val src = ExifInterface(from.absolutePath)
        val dst = ExifInterface(to.absolutePath)
        for (tag in EXIF_TAGS) src.getAttribute(tag)?.let { dst.setAttribute(tag, it) }
        dst.setAttribute(ExifInterface.TAG_SOFTWARE, MARK)
        dst.saveAttributes()
    }
}
