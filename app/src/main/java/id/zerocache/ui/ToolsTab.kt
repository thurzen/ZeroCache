package id.zerocache.ui

import android.media.MediaScannerConnection
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.zerocache.MainViewModel
import id.zerocache.Permissions
import id.zerocache.UiState
import id.zerocache.data.AppDetail
import id.zerocache.data.AppTools
import id.zerocache.data.Deduplicator
import id.zerocache.data.Exclusions
import id.zerocache.data.ImageCompressor
import id.zerocache.data.Release
import id.zerocache.data.Updater
import id.zerocache.data.StorageAnalysis
import id.zerocache.data.StorageAnalyzer
import id.zerocache.data.toReadableSize
import id.zerocache.work.AutoCleanWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private enum class Tool(val title: String, val desc: String) {
    DEDUPE("🗂️ Duplikat persis", "File yang isinya sama byte-per-byte"),
    COMPRESS("🗜️ Kompres foto", "Perkecil ukuran foto JPEG, tampilan nyaris sama"),
    ANALYZE("📊 Analisis penyimpanan", "Apa yang paling makan tempat"),
    APPS("📱 Kontrol aplikasi", "Urutkan, ekspor APK, uninstall, info"),
    SCHEDULE("⏰ Jadwal otomatis", "Hapus sampah sendiri saat dicas"),
    EXCLUDE("🛡️ Pengecualian", "Folder yang tidak boleh disentuh"),
    DEFAULTS("⭐ Aplikasi default", "Lihat & reset default"),
    INFO("ℹ️ Info & cek update", "Versi aplikasi, update, kode sumber"),
}

private val ROOT get() = Environment.getExternalStorageDirectory().absolutePath
private fun String.short() = removePrefix(ROOT).ifEmpty { "/" }

@Composable
fun ToolsTab(ui: UiState, vm: MainViewModel, perms: Permissions) {
    var open by remember { mutableStateOf<Tool?>(null) }
    BackHandler(enabled = open != null) { open = null }
    val tool = open
    if (tool == null) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(Tool.entries) { t ->
                Card(Modifier.fillMaxWidth().clickable { open = t }) {
                    Column(Modifier.padding(16.dp)) {
                        Text(t.title, fontWeight = FontWeight.Bold)
                        Text(t.desc, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        return
    }
    Column {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { open = null }) { Text("← Alat") }
            Text(tool.title, fontWeight = FontWeight.Bold)
        }
        when (tool) {
            Tool.DEDUPE -> DedupeTool(vm, perms)
            Tool.COMPRESS -> CompressTool(vm, perms)
            Tool.ANALYZE -> AnalyzeTool(perms)
            Tool.APPS -> AppControlTool(ui, vm)
            Tool.SCHEDULE -> ScheduleTool(perms)
            Tool.EXCLUDE -> ExcludeTool()
            Tool.DEFAULTS -> DefaultAppsTab(perms.tick)
            Tool.INFO -> InfoTool()
        }
    }
}

@Composable
private fun NeedFiles(perms: Permissions): Boolean {
    if (perms.files) return false
    val ctx = LocalContext.current
    Column(Modifier.padding(16.dp)) {
        Text("Fitur ini butuh izin \"Akses kelola semua file\".")
        Button(onClick = { ctx.openAllFilesAccess() }) { Text("Beri izin") }
    }
    return true
}

// ---------------- Duplikat ----------------

private enum class KeepRule(val label: String) { OLDEST("Tertua"), ORIGINAL("Folder asli"), NEWEST("Terbaru") }

/** Folder yang biasanya berisi salinan (unduhan, kiriman chat, backup) dan bukan lokasi asli. */
private val COPY_HINTS = listOf("/download", "/whatsapp", "/telegram", "/android/media", "/backup", "/sent", "/copy", "(1)", "/pictures/screenshots")

private fun originalScore(f: java.io.File): Int {
    val p = f.absolutePath.lowercase()
    var score = COPY_HINTS.count { p.contains(it) } * 10
    if (p.contains("/dcim/camera")) score -= 20
    return score * 1000 + p.count { it == '/' } * 10 + p.length / 20
}

private fun pickKeep(files: List<java.io.File>, rule: KeepRule): java.io.File = when (rule) {
    KeepRule.OLDEST -> files.minBy { it.lastModified() }
    KeepRule.NEWEST -> files.maxBy { it.lastModified() }
    KeepRule.ORIGINAL -> files.minBy { originalScore(it) }
}

private fun isMedia(f: java.io.File) = f.extension.lowercase() in Deduplicator.MEDIA_EXT
private fun isVideo(f: java.io.File) = f.extension.lowercase() in setOf("mp4", "mov", "3gp", "mkv", "webm")

/** Satu kelompok kembar di UI: file mana yang disimpan bisa diganti, dan kelompok bisa tidak dicentang. */
private class DupUi(val files: List<java.io.File>, keep: java.io.File, checked: Boolean) {
    var keep by mutableStateOf(keep)
    var checked by mutableStateOf(checked)
    val size = files.first().length()
    val toDelete get() = files.filter { it != keep }
}

@Composable
private fun Thumb(f: java.io.File, modifier: Modifier = Modifier) {
    val bmp by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, f) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val size = android.util.Size(192, 192)
                val b = if (isVideo(f)) android.media.ThumbnailUtils.createVideoThumbnail(f, size, null)
                else android.media.ThumbnailUtils.createImageThumbnail(f, size, null)
                b.asImageBitmap()
            }.getOrNull()
        }
    }
    androidx.compose.foundation.layout.Box(
        modifier.size(64.dp).androidx_clip(),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) androidx.compose.foundation.Image(b, null, Modifier.size(64.dp),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Text(if (isMedia(f)) "🖼️" else "📄")
        if (isVideo(f)) Text("▶", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold)
    }
}

private fun Modifier.androidx_clip() = this.then(
    Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
)

@Composable
private fun DedupeTool(vm: MainViewModel, perms: Permissions) {
    if (NeedFiles(perms)) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mediaOnly by remember { mutableStateOf(true) }
    var rule by remember { mutableStateOf(KeepRule.ORIGINAL) }
    var status by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var groups by remember { mutableStateOf<List<DupUi>>(emptyList()) }
    var confirm by remember { mutableStateOf(false) }
    val chosen = groups.filter { it.checked }
    val delFiles = chosen.flatMap { it.toDelete }
    val wasted = chosen.sumOf { it.size * it.toDelete.size }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Hanya file yang identik byte-per-byte. Di tiap kelompok, file bertanda ✔ DISIMPAN, yang ✖ DIHAPUS. " +
                "Ketuk file mana pun untuk memilihnya sebagai yang disimpan.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = mediaOnly, onClick = { mediaOnly = true }, label = { Text("Foto & video") })
                FilterChip(selected = !mediaOnly, onClick = { mediaOnly = false }, label = { Text("Semua file") })
            }
            Text("Simpan otomatis yang:", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                KeepRule.entries.forEach { r ->
                    FilterChip(selected = rule == r, onClick = {
                        rule = r; groups.forEach { it.keep = pickKeep(it.files, r) }
                    }, label = { Text(r.label) })
                }
            }
            if (rule == KeepRule.ORIGINAL) Text("Folder asli = DCIM/Camera dulu; salinan di Download, WhatsApp, Telegram, backup yang dihapus.",
                style = MaterialTheme.typography.labelSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !scanning, onClick = {
                    scanning = true; groups = emptyList()
                    scope.launch {
                        val found = Deduplicator(Exclusions(ctx)).scan(mediaOnly) { status = it }
                        // Foto & video dicentang otomatis; file program/backup harus dicentang sendiri.
                        groups = found.map { g ->
                            val files = listOf(g.keep) + g.duplicates
                            DupUi(files, pickKeep(files, rule), checked = files.all { isMedia(it) })
                        }
                        status = "${groups.size} kelompok kembar"; scanning = false
                    }
                }) { Text(if (scanning) "Memindai…" else "Cari duplikat") }
                if (delFiles.isNotEmpty()) Button(onClick = { confirm = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text("Hapus ${delFiles.size} (${wasted.toReadableSize()})")
                }
            }
            Text(status, style = MaterialTheme.typography.labelMedium)
            if (groups.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { groups.forEach { it.checked = true } }) { Text("Centang semua") }
                TextButton(onClick = { groups.forEach { it.checked = false } }) { Text("Kosongkan") }
                TextButton(onClick = { groups.forEach { it.checked = it.files.all(::isMedia) } }) { Text("Media saja") }
            }
        }
        items(groups.take(300), key = { it.files.first().absolutePath }) { g ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = g.checked, onCheckedChange = { g.checked = it })
                        Text("${g.size.toReadableSize()} × ${g.files.size}" + if (!g.files.all(::isMedia)) " · file program/backup, cek dulu" else "",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    g.files.forEach { f ->
                        val keep = f == g.keep
                        Row(Modifier.fillMaxWidth().clickable { g.keep = f }, verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Thumb(f)
                            Column(Modifier.weight(1f)) {
                                Text(if (keep) "✔ DISIMPAN" else if (g.checked) "✖ DIHAPUS" else "– dibiarkan",
                                    fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium,
                                    color = if (keep) MaterialTheme.colorScheme.primary else if (g.checked) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(f.parentFile?.absolutePath?.short() ?: "/", style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (keep) FontWeight.Bold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(f.name + " · " + DateFormat.getDateInstance(DateFormat.SHORT).format(Date(f.lastModified())),
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (groups.size > 300) item { Text("Menampilkan 300 dari ${groups.size} kelompok. Kelompok lain tetap ikut dihapus sesuai centang dan aturan.",
            style = MaterialTheme.typography.labelSmall) }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Hapus ${delFiles.size} salinan?") },
        text = { Text("Dari ${chosen.size} kelompok yang dicentang, file ✔ disimpan dan salinan ✖ dihapus (${wasted.toReadableSize()}). Tidak bisa dibatalkan.") },
        confirmButton = {
            Button(onClick = {
                confirm = false
                scope.launch {
                    val targets = delFiles
                    val (n, bytes) = withContext(Dispatchers.IO) {
                        var n = 0; var b = 0L
                        targets.forEach { f -> val len = f.length(); if (f.delete()) { n++; b += len } }
                        n to b
                    }
                    MediaScannerConnection.scanFile(ctx, targets.map { it.absolutePath }.toTypedArray(), null, null)
                    vm.record(bytes, n)
                    groups = groups.filter { !it.checked }; status = "$n salinan dihapus (${bytes.toReadableSize()})"
                }
            }) { Text("Hapus") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Batal") } },
    )
}

// ---------------- Kompres foto ----------------

@Composable
private fun CompressTool(vm: MainViewModel, perms: Permissions) {
    if (NeedFiles(perms)) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var everywhere by remember { mutableStateOf(false) }
    var quality by remember { mutableIntStateOf(80) }
    var maxSide by remember { mutableIntStateOf(0) }
    var files by remember { mutableStateOf<List<java.io.File>>(emptyList()) }
    var estimate by remember { mutableStateOf(-1L) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val compressor = remember { ImageCompressor(Exclusions(ctx)) }
    val total = files.sumOf { it.length() }

    fun reEstimate() {
        if (files.isEmpty()) return
        estimate = -1L
        scope.launch { estimate = compressor.estimate(files, quality, maxSide) }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Foto JPEG disimpan ulang dengan kualitas lebih rendah. Mata biasanya tidak melihat bedanya di layar HP, " +
                "tapi detail kecil hilang dan TIDAK bisa dikembalikan. Tanggal, lokasi, dan info kamera tetap disimpan.",
                style = MaterialTheme.typography.bodySmall)
            Text("Tips: lindungi folder penting lewat 🛡️ Pengecualian, atau backup dulu foto yang berharga.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        item {
            Text("Lokasi", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = !everywhere, onClick = { everywhere = false; files = emptyList() }, label = { Text("Kamera & Pictures") })
                FilterChip(selected = everywhere, onClick = { everywhere = true; files = emptyList() }, label = { Text("Semua folder") })
            }
            Text("Kualitas", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(90 to "Tinggi 90", 80 to "Seimbang 80", 70 to "Hemat 70").forEach { (q, l) ->
                    FilterChip(selected = quality == q, onClick = { quality = q; reEstimate() }, label = { Text(l) })
                }
            }
            Text("Resolusi maksimal", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "Asli", 4000 to "4000px", 2560 to "2560px").forEach { (s, l) ->
                    FilterChip(selected = maxSide == s, onClick = { maxSide = s; reEstimate() }, label = { Text(l) })
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !busy, onClick = {
                    busy = true; files = emptyList(); estimate = -1L
                    job = scope.launch {
                        try {
                            files = compressor.scan(everywhere, 500_000L) { status = it }
                            status = "${files.size} foto ≥500 KB belum dikompres"
                            estimate = compressor.estimate(files, quality, maxSide)
                        } finally { busy = false }
                    }
                }) { Text("Cari foto") }
                if (files.isNotEmpty() && !busy) Button(onClick = { confirm = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text("Kompres ${files.size}")
                }
                if (busy) OutlinedButton(onClick = { job?.cancel() }) { Text("STOP") }
            }
            if (busy && progress > 0f) LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth().height(6.dp))
            Text(status, style = MaterialTheme.typography.labelMedium)
            if (files.isNotEmpty()) Text(
                "Total ${total.toReadableSize()} · perkiraan hemat " +
                    when { estimate < 0 -> "menghitung…"; estimate == 0L -> "sedikit (foto sudah kecil)"; else -> "± ${estimate.toReadableSize()}" },
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
            )
        }
        items(files.take(100), key = { it.absolutePath }) { f ->
            Row {
                Text(f.absolutePath.short(), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(f.length().toReadableSize(), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (files.size > 100) item { Text("…dan ${files.size - 100} foto lain", style = MaterialTheme.typography.labelSmall) }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Kompres ${files.size} foto?") },
        text = {
            Text("Kualitas $quality" + (if (maxSide > 0) ", maks ${maxSide}px" else ", resolusi asli") +
                ". Foto asli akan DITIMPA dan tidak bisa dikembalikan. Foto yang hasilnya tidak lebih kecil ≥10% dibiarkan.")
        },
        confirmButton = {
            Button(onClick = {
                confirm = false; busy = true; progress = 0f
                val targets = files
                job = scope.launch {
                    var result: id.zerocache.data.CompressResult? = null
                    try {
                        result = compressor.compress(targets, quality, maxSide) { i, n, saved ->
                            progress = i.toFloat() / n; status = "$i / $n · hemat ${saved.toReadableSize()}"
                        }
                    } finally {
                        MediaScannerConnection.scanFile(ctx, targets.map { it.absolutePath }.toTypedArray(), null, null)
                        busy = false; progress = 0f; files = emptyList()
                        result?.let {
                            vm.record(it.savedBytes, it.files)
                            status = "${it.files} foto dikompres, hemat ${it.savedBytes.toReadableSize()} (${it.skipped} dilewati)"
                        } ?: run { status = "Dihentikan. Foto yang sudah dikompres tetap tersimpan." }
                    }
                }
            }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Kompres") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Batal") } },
    )
}

// ---------------- Analisis ----------------

@Composable
private fun AnalyzeTool(perms: Permissions) {
    if (NeedFiles(perms)) return
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<StorageAnalysis?>(null) }
    var busy by remember { mutableStateOf(false) }
    val excl = Exclusions(LocalContext.current)
    var excludedTick by remember { mutableIntStateOf(0) }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = { busy = true; scope.launch { result = StorageAnalyzer().analyze(); busy = false } }) {
                    Text(if (result == null) "Analisis" else "Analisis ulang")
                }
                if (busy) CircularProgressIndicator(Modifier.size(22.dp))
            }
        }
        val r = result ?: return@LazyColumn
        item { Text("Per jenis file · total ${r.totalBytes.toReadableSize()}", fontWeight = FontWeight.Bold) }
        items(r.byCategory.toList()) { (cat, bytes) ->
            Column {
                Row { Text(cat.label, Modifier.weight(1f)); Text(bytes.toReadableSize(), fontWeight = FontWeight.Medium) }
                LinearProgressIndicator(progress = { bytes.toFloat() / r.totalBytes.coerceAtLeast(1) }, Modifier.fillMaxWidth().height(6.dp))
            }
        }
        item { Text("Folder terbesar", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp)) }
        items(r.topFolders, key = { it.folder.absolutePath + excludedTick }) { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.folder.absolutePath.short(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${f.files} file", style = MaterialTheme.typography.labelSmall)
                }
                Text(f.bytes.toReadableSize(), fontWeight = FontWeight.Medium)
                TextButton(onClick = { excl.add(f.folder.absolutePath); excludedTick++ }) { Text("Lindungi") }
            }
        }
    }
}

// ---------------- Kontrol aplikasi ----------------

private enum class AppSort(val label: String) { SIZE("Ukuran"), NAME("Nama"), INSTALLED("Terbaru"), IDLE("Lama tak dipakai") }

@Composable
private fun AppControlTool(ui: UiState, vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tools = remember { AppTools(ctx) }
    val details = remember(ui.apps) { tools.details(ui.apps.filter { !it.isSystem }, vm.booster.lastUsedMap()) }
    var sort by remember { mutableStateOf(AppSort.SIZE) }
    var menuFor by remember { mutableStateOf<AppDetail?>(null) }
    val fmt = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val sorted = when (sort) {
        AppSort.SIZE -> details.sortedByDescending { it.entry.totalBytes }
        AppSort.NAME -> details.sortedBy { it.entry.label.lowercase() }
        AppSort.INSTALLED -> details.sortedByDescending { it.installedAt }
        AppSort.IDLE -> details.sortedBy { it.lastUsed }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppSort.entries.forEach { s -> FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) }) }
            }
            Text("${details.size} aplikasi user", style = MaterialTheme.typography.labelMedium)
        }
        items(sorted, key = { it.entry.packageName }) { d ->
            Card(Modifier.fillMaxWidth().clickable { menuFor = d }) {
                Column(Modifier.padding(12.dp)) {
                    Row { Text(d.entry.label, Modifier.weight(1f), fontWeight = FontWeight.Medium, maxLines = 1); Text(d.entry.totalBytes.toReadableSize()) }
                    Text(
                        "v${d.versionName ?: "?"} · dipasang ${fmt.format(Date(d.installedAt))} · " +
                            (if (d.lastUsed > 0) "dibuka ${fmt.format(Date(d.lastUsed))}" else "belum tercatat dibuka"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }

    menuFor?.let { d ->
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(d.entry.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(d.entry.packageName, style = MaterialTheme.typography.bodySmall)
                    Text("App ${d.entry.appBytes.toReadableSize()} · Data ${d.entry.dataBytes.toReadableSize()} · Cache ${d.entry.cacheBytes.toReadableSize()}")
                    OutlinedButton(onClick = {
                        scope.launch {
                            val f = tools.exportApk(d.entry.packageName, d.entry.label)
                            vm.toast(if (f != null) "APK disimpan: ${f.absolutePath.short()}" else "Gagal ekspor (butuh izin file)")
                        }
                        menuFor = null
                    }, modifier = Modifier.fillMaxWidth()) { Text("💾 Ekspor APK ke Download/ZeroCache") }
                    OutlinedButton(onClick = { vm.cleanOne(d.entry); menuFor = null }, modifier = Modifier.fillMaxWidth()) { Text("🧹 Hapus cache") }
                    OutlinedButton(onClick = { ctx.openAppInfo(d.entry.packageName); menuFor = null }, modifier = Modifier.fillMaxWidth()) { Text("ℹ️ Info aplikasi") }
                    OutlinedButton(onClick = { vm.queueUninstall(listOf(d.entry.packageName)); menuFor = null }, modifier = Modifier.fillMaxWidth()) {
                        Text("🗑 Uninstall", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menuFor = null }) { Text("Tutup") } },
        )
    }
}

// ---------------- Jadwal ----------------

@Composable
private fun ScheduleTool(perms: Permissions) {
    val ctx = LocalContext.current
    var days by remember { mutableIntStateOf(AutoCleanWorker.currentDays(ctx)) }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Hapus file sampah otomatis saat HP sedang dicas & baterai tidak lemah. Tanpa internet, tanpa iklan.")
        Text("Hapus cache aplikasi tetap manual, karena Aksesibilitas butuh layar menyala. Isi tempat sampah tidak ikut dikosongkan otomatis.",
            style = MaterialTheme.typography.bodySmall)
        if (!perms.files) Text("⚠️ Butuh izin \"Akses kelola semua file\" supaya jadwal bisa bekerja.", color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "Mati", 1 to "Harian", 3 to "3 hari", 7 to "Mingguan").forEach { (d, l) ->
                FilterChip(selected = days == d, onClick = { days = d; AutoCleanWorker.schedule(ctx, d) }, label = { Text(l) })
            }
        }
        Text(if (days == 0) "Jadwal mati" else "Aktif: tiap $days hari", fontWeight = FontWeight.Bold)
    }
}

// ---------------- Pengecualian ----------------

@Composable
private fun ExcludeTool() {
    val ex = Exclusions(LocalContext.current)
    var list by remember { mutableStateOf(ex.all()) }
    var input by remember { mutableStateOf("") }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Folder di sini tidak akan disentuh pembersih sampah, duplikat, file besar, maupun jadwal otomatis.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(value = input, onValueChange = { input = it }, label = { Text("Path, mis. /DCIM/Camera") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(enabled = input.isNotBlank(), onClick = {
                val path = if (input.startsWith(ROOT)) input else ROOT + "/" + input.trim().trimStart('/')
                ex.add(path); list = ex.all(); input = ""
            }) { Text("Tambah") }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("DCIM/Camera", "Documents", "WhatsApp").forEach { p ->
                    OutlinedButton(onClick = { ex.add("$ROOT/$p"); list = ex.all() }) { Text(p) }
                }
            }
        }
        if (list.isEmpty()) item { Text("Belum ada pengecualian.", style = MaterialTheme.typography.bodySmall) }
        items(list) { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🛡️ ${p.short()}", Modifier.weight(1f))
                TextButton(onClick = { ex.remove(p); list = ex.all() }) { Text("Hapus") }
            }
        }
    }
}

// ---------------- Info & update ----------------

private const val REPO_URL = "https://github.com/thurzen/ZeroCache"

private sealed interface UpdState {
    data object Idle : UpdState
    data object Checking : UpdState
    data class Latest(val version: String) : UpdState
    data class Available(val release: Release) : UpdState
    data class Downloading(val release: Release, val progress: Float) : UpdState
    data class Ready(val file: java.io.File) : UpdState
    data class Failed(val reason: String) : UpdState
}

@Composable
private fun InfoTool() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"
    }
    var state by remember { mutableStateOf<UpdState>(UpdState.Idle) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun open(url: String) {
        runCatching {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    fun install(f: java.io.File) {
        if (!Updater.canInstall(ctx)) {
            vmToast(ctx, "Izinkan \"Pasang aplikasi tak dikenal\" untuk ZeroCache, lalu tekan Pasang lagi")
            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:${ctx.packageName}")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        Updater.install(ctx, f)
    }
    fun download(r: Release) {
        state = UpdState.Downloading(r, 0f)
        job = scope.launch {
            state = try {
                val f = Updater.download(ctx, r) { p -> state = UpdState.Downloading(r, p) }
                install(f); UpdState.Ready(f)
            } catch (e: kotlinx.coroutines.CancellationException) { UpdState.Available(r) }
            catch (e: Exception) { UpdState.Failed(e.message ?: "Download gagal") }
        }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("⚡ ZeroCache", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    Text("Versi $version", style = MaterialTheme.typography.bodyMedium)
                    Text("Gratis · open source (MIT) · berjalan offline", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            when (val st = state) {
                UpdState.Idle, is UpdState.Latest, is UpdState.Failed -> Button(
                    onClick = {
                        state = UpdState.Checking
                        scope.launch {
                            state = try {
                                val r = Updater.latest()
                                if (Updater.isNewer(r.version, version)) UpdState.Available(r) else UpdState.Latest(r.version)
                            } catch (e: Exception) { UpdState.Failed("Tidak bisa terhubung. Cek koneksi internet.") }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text("🔄 Cek update", fontWeight = FontWeight.Bold) }
                UpdState.Checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(22.dp)); Text("Mengecek versi terbaru…")
                }
                is UpdState.Available -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Versi ${st.release.version} tersedia (${st.release.apkBytes.toReadableSize()})",
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    if (st.release.notes.isNotBlank()) Text(st.release.notes, style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { download(st.release) }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text("⬇️ Download & pasang", fontWeight = FontWeight.Bold)
                    }
                }
                is UpdState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Mendownload ${st.release.version}… ${(st.progress * 100).toInt()}%")
                    LinearProgressIndicator(progress = { st.progress }, Modifier.fillMaxWidth().height(8.dp))
                    OutlinedButton(onClick = { job?.cancel() }) { Text("Batal") }
                }
                is UpdState.Ready -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Download selesai. Tekan \"Update\" di jendela penginstal.", fontWeight = FontWeight.Bold)
                    Button(onClick = { install(st.file) }, modifier = Modifier.fillMaxWidth()) { Text("📦 Pasang") }
                }
            }
            when (val st = state) {
                is UpdState.Latest -> Text("✅ Sudah versi terbaru ($version).", color = MaterialTheme.colorScheme.primary)
                is UpdState.Failed -> Text("⚠️ ${st.reason}", color = MaterialTheme.colorScheme.error)
                else -> {}
            }
        }
        item {
            Text("Semua fitur ZeroCache berjalan tanpa internet. Internet hanya dipakai saat kamu menekan Cek update: " +
                "mengambil info versi dari GitHub dan mendownload APK-nya. Tidak ada pengecekan di latar belakang, tidak ada data HP yang dikirim.",
                style = MaterialTheme.typography.bodySmall)
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { open(REPO_URL) }, modifier = Modifier.fillMaxWidth()) { Text("📂 Kode sumber di GitHub") }
                OutlinedButton(onClick = { open("$REPO_URL/issues") }, modifier = Modifier.fillMaxWidth()) { Text("🐞 Laporkan masalah") }
            }
        }
    }
}

private fun vmToast(ctx: android.content.Context, msg: String) =
    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
