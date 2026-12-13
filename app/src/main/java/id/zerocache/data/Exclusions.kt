package id.zerocache.data

import android.content.Context
import java.io.File

/**
 * Folder/file yang tidak boleh disentuh pemindai (sampah, duplikat, file besar, jadwal otomatis).
 * Disimpan sebagai path absolut; semua isi di bawahnya ikut dikecualikan.
 */
class Exclusions(context: Context) {
    private val prefs = context.getSharedPreferences("exclusions", Context.MODE_PRIVATE)

    fun all(): List<String> = prefs.getStringSet("paths", emptySet())!!.sorted()

    fun add(path: String) { prefs.edit().putStringSet("paths", (all() + path.trimEnd('/')).toSet()).apply() }
    fun remove(path: String) { prefs.edit().putStringSet("paths", (all() - path).toSet()).apply() }

    /** Pencocok cepat untuk dipakai berulang saat memindai. */
    fun matcher(): (File) -> Boolean {
        val list = all()
        if (list.isEmpty()) return { false }
        return { f -> val p = f.absolutePath; list.any { p == it || p.startsWith("$it/") } }
    }
}
