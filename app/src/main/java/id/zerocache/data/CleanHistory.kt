package id.zerocache.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class CleanRecord(val timeMillis: Long, val bytesFreed: Long, val appsCleaned: Int, val filesDeleted: Int)

private val Context.store by preferencesDataStore("zerocache")
private val HISTORY = stringPreferencesKey("history")
private const val MAX_RECORDS = 100

/** Riwayat pembersihan, disimpan lokal di DataStore. Format baris: waktu|byte|app|file. */
class CleanHistory(private val context: Context) {

    val records: Flow<List<CleanRecord>> = context.store.data.map { prefs ->
        prefs[HISTORY].orEmpty().lineSequence().mapNotNull { line ->
            val p = line.split('|')
            if (p.size != 4) null
            else runCatching { CleanRecord(p[0].toLong(), p[1].toLong(), p[2].toInt(), p[3].toInt()) }.getOrNull()
        }.toList()
    }

    suspend fun add(r: CleanRecord) {
        context.store.edit { prefs ->
            val lines = listOf("${r.timeMillis}|${r.bytesFreed}|${r.appsCleaned}|${r.filesDeleted}") +
                prefs[HISTORY].orEmpty().lines().filter { it.isNotBlank() }
            prefs[HISTORY] = lines.take(MAX_RECORDS).joinToString("\n")
        }
    }

    suspend fun clear() { context.store.edit { it.remove(HISTORY) } }
}
