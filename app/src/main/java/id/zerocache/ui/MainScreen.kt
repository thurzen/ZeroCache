package id.zerocache.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.zerocache.CleanScope
import id.zerocache.QUICK_RECENT_DAYS
import id.zerocache.MainViewModel
import id.zerocache.Permissions
import id.zerocache.SortBy
import id.zerocache.UiState
import id.zerocache.data.AppEntry
import id.zerocache.data.CleanRecord
import id.zerocache.data.JunkKind
import id.zerocache.data.toReadableSize
import id.zerocache.service.CleanProgress
import java.text.DateFormat
import java.util.Date

private enum class Tab(val title: String) { TURBO("Turbo"), APPS("Aplikasi"), JUNK("Sampah"), TOOLS("Alat"), HISTORY("Riwayat") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel, perms: Permissions) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val records by vm.records.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.TURBO) }
    var confirmHarsh by remember { mutableStateOf<CleanScope?>(null) }
    var showResult by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    // Uninstall berantai: tiap dialog sistem selesai → buka yang berikutnya. Dipakai tab Turbo & Alat.
    val uninstaller = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.popUninstall() }
    LaunchedEffect(ui.uninstallQueue) {
        val pkg = ui.uninstallQueue.firstOrNull()
        if (pkg != null) {
            @Suppress("DEPRECATION")
            uninstaller.launch(Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:$pkg")).putExtra(Intent.EXTRA_RETURN_RESULT, true))
        } else vm.refresh()
    }

    LaunchedEffect(ui.message) { ui.message?.let { snackbar.showSnackbar(it); vm.consumeMessage() } }
    LaunchedEffect(progress.running) { if (!progress.running && progress.stage == "Selesai") showResult = true }

    Scaffold(
        topBar = { TopAppBar(title = { Text("⚡ ZeroCache", fontWeight = FontWeight.Bold) }) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t }, label = { Text(t.title) },
                        icon = {
                            Icon(
                                when (t) { Tab.TURBO -> Icons.Filled.Star; Tab.APPS -> Icons.Filled.Home; Tab.JUNK -> Icons.Filled.Delete; Tab.TOOLS -> Icons.Filled.Settings; Tab.HISTORY -> Icons.Filled.List },
                                contentDescription = null,
                            )
                        },
                    )
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!perms.usage || !perms.accessibility) PermissionBanner(perms)
            when (tab) {
                Tab.TURBO -> TurboTab(ui, vm, perms)
                Tab.APPS -> AppsTab(ui, vm, perms.usage, onHarsh = { confirmHarsh = it })
                Tab.JUNK -> JunkTab(ui, vm, perms)
                Tab.TOOLS -> ToolsTab(ui, vm, perms)
                Tab.HISTORY -> HistoryTab(records, progress, onClear = vm::clearHistory)
            }
        }
    }

    confirmHarsh?.let { scope ->
        val count = vm.cacheTargets(scope).size
        val quick = scope == CleanScope.QUICK
        AlertDialog(
            onDismissRequest = { confirmHarsh = null },
            title = { Text(if (quick) "⚡ BERSIH CEPAT?" else "🧹 BERSIH TOTAL?") },
            text = {
                Text(
                    "• Hapus file sampah di penyimpanan${if (perms.files) "" else " (dilewati: izin file belum ada)"}\n" +
                        "• Hapus cache $count aplikasi " +
                        (if (quick) "yang dibuka $QUICK_RECENT_DAYS hari terakhir & cache-nya ≥20 MB\n" else "(semua yang punya cache)\n") +
                        (if (ui.forceStopFirst) "• Paksa berhenti tiap app sebelum dibersihkan\n" else "") +
                        (if (!perms.usage) "\n⚠️ Akses penggunaan belum aktif, jadi semua app diproses.\n" else "") +
                        "\nJangan sentuh layar sampai selesai. Tekan STOP di bawah layar untuk berhenti.",
                )
            },
            confirmButton = { Button(onClick = { confirmHarsh = null; vm.harshClean(scope) }) { Text("Bersihkan") } },
            dismissButton = { TextButton(onClick = { confirmHarsh = null }) { Text("Batal") } },
        )
    }

    if (progress.running) ProgressDialog(progress, onStop = vm::stop)

    if (showResult && !progress.running) {
        val last = records.firstOrNull()
        AlertDialog(
            onDismissRequest = { showResult = false },
            title = { Text("Selesai ✨") },
            text = {
                Text(
                    "Ruang dibebaskan: ${(last?.bytesFreed ?: 0).toReadableSize()}\n" +
                        "Aplikasi dibersihkan: ${progress.appsCleaned}\n" +
                        "Dibatasi: ${progress.appsRestricted}\n" +
                        "Dilewati: ${progress.appsSkipped}\n" +
                        "File sampah dihapus: ${progress.filesDeleted}",
                )
            },
            confirmButton = { TextButton(onClick = { showResult = false }) { Text("OK") } },
        )
    }
}

@Composable
private fun PermissionBanner(perms: Permissions) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("Izin belum lengkap", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!perms.usage) TextButton(onClick = { ctx.openUsageAccess() }) { Text("Akses penggunaan") }
                if (!perms.accessibility) TextButton(onClick = { ctx.openAccessibility() }) { Text("Aksesibilitas") }
            }
        }
    }
}

@Composable
private fun StorageCard(ui: UiState) {
    val s = ui.summary ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text("Penyimpanan internal", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${s.usedBytes.toReadableSize()} / ${s.totalBytes.toReadableSize()}")
            }
            LinearProgressIndicator(
                progress = { if (s.totalBytes > 0) s.usedBytes.toFloat() / s.totalBytes else 0f },
                modifier = Modifier.fillMaxWidth().height(10.dp),
            )
            Text("Kosong ${s.freeBytes.toReadableSize()} · Bisa dibersihkan ±${ui.estimatedJunkBytes.toReadableSize()}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun AppsTab(ui: UiState, vm: MainViewModel, usage: Boolean, onHarsh: (CleanScope) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { StorageCard(ui) }
        item {
            val quick = ui.quickApps
            Button(
                onClick = { onHarsh(CleanScope.QUICK) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("⚡ BERSIH CEPAT", fontSize = 20.sp, fontWeight = FontWeight.Black)
                    Text(
                        if (usage) "${quick.size} app baru dipakai · ${quick.sumOf { it.cacheBytes }.toReadableSize()} · harian"
                        else "Butuh Akses penggunaan untuk memilih app",
                        fontSize = 12.sp,
                    )
                }
            }
        }
        item {
            val days = ui.daysSinceFull
            OutlinedButton(onClick = { onHarsh(CleanScope.FULL) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🧹 BERSIH TOTAL · ${ui.fullApps.size} app", fontWeight = FontWeight.Bold)
                    Text(
                        (if (days == null) "Belum pernah" else if (days == 0) "Terakhir hari ini" else "Terakhir $days hari lalu") +
                            " · disarankan seminggu sekali",
                        fontSize = 12.sp,
                        color = if (ui.fullDue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Paksa berhenti dulu", fontWeight = FontWeight.Medium)
                    Text("Supaya app tidak langsung menulis ulang cache", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = ui.forceStopFirst, onCheckedChange = vm::setForceStop)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = !ui.showSystem, onClick = { vm.setShowSystem(false) }, label = { Text("User") })
                FilterChip(selected = ui.showSystem, onClick = { vm.setShowSystem(true) }, label = { Text("+ Sistem") })
                Spacer(Modifier.width(8.dp))
                SortBy.entries.forEach { s ->
                    FilterChip(selected = ui.sortBy == s, onClick = { vm.setSort(s) }, label = { Text(s.label) })
                }
            }
        }
        if (ui.loadingApps && ui.apps.isEmpty()) item {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        items(ui.visibleApps, key = { it.packageName }) { app -> AppRow(app, ui.sortBy) { vm.cleanOne(app) } }
    }
}

@Composable
private fun AppRow(app: AppEntry, sortBy: SortBy, onClean: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(app.label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "Cache ${app.cacheBytes.toReadableSize()} · Data ${app.dataBytes.toReadableSize()} · Total ${app.totalBytes.toReadableSize()}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            val highlight = when (sortBy) { SortBy.CACHE -> app.cacheBytes; SortBy.DATA -> app.dataBytes; SortBy.TOTAL -> app.totalBytes }
            Text(highlight.toReadableSize(), fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
            OutlinedButton(onClick = onClean, enabled = app.cacheBytes > 0 || app.totalBytes == 0L) { Text("Bersih") }
        }
    }
}

@Composable
private fun JunkTab(ui: UiState, vm: MainViewModel, perms: Permissions) {
    val ctx = LocalContext.current
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Deep File & Residual Junk Scanner", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Mencari folder .cache, .tmp, .log, .exo, thumbnail, folder kosong, dan sisa app yang sudah di-uninstall. " +
                "Foto, video, dan dokumen tidak disentuh.", style = MaterialTheme.typography.bodySmall)
        }
        if (!perms.files) item {
            Button(onClick = { ctx.openAllFilesAccess() }) { Text("Beri izin akses semua file") }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::scanJunk, enabled = perms.files && !ui.junkScanning) {
                    Text(if (ui.junkScanning) "Memindai… ${ui.junkScanned}" else "Pindai")
                }
                if (ui.junk.isNotEmpty()) Button(
                    onClick = vm::deleteJunkOnly,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Hapus ${ui.junk.size} item (${ui.junk.sumOf { it.bytes }.toReadableSize()})") }
            }
        }
        if (ui.junk.isNotEmpty()) {
            item {
                val groups = ui.junk.groupBy { it.kind }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        JunkKind.entries.forEach { k ->
                            val g = groups[k] ?: return@forEach
                            Text("${k.label}: ${g.size} · ${g.sumOf { it.bytes }.toReadableSize()}")
                        }
                    }
                }
            }
            items(ui.junk.take(300), key = { it.file.absolutePath }) { j ->
                Column {
                    Text(j.file.absolutePath.removePrefix("/storage/emulated/0"), style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${j.kind.label} · ${j.bytes.toReadableSize()}", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary)
                    HorizontalDivider(Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun HistoryTab(records: List<CleanRecord>, last: CleanProgress, onClear: () -> Unit) {
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Total dibersihkan", style = MaterialTheme.typography.labelMedium)
                    Text(records.sumOf { it.bytesFreed }.toReadableSize(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                }
                if (records.isNotEmpty()) TextButton(onClick = onClear) { Text("Hapus riwayat") }
            }
        }
        items(records) { r ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(fmt.format(Date(r.timeMillis)), fontWeight = FontWeight.Medium)
                        Text("${r.appsCleaned} app · ${r.filesDeleted} file", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(r.bytesFreed.toReadableSize(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (last.log.isNotEmpty()) {
            item { Text("Log sesi terakhir", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp)) }
            items(last.log) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun ProgressDialog(p: CleanProgress, onStop: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(p.stage.ifBlank { "Membersihkan…" }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p.total > 0) LinearProgressIndicator(progress = { p.index.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                if (p.currentApp.isNotBlank()) Text("Sedang: ${p.currentApp} (${p.index}/${p.total})")
                Text("App dibersihkan: ${p.appsCleaned} · File terhapus: ${p.filesDeleted}")
                p.log.take(5).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(onClick = onStop, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                Text("STOP DARURAT")
            }
        },
    )
}

