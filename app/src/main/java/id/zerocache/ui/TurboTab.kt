package id.zerocache.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.zerocache.CleanScope
import id.zerocache.MainViewModel
import id.zerocache.Permissions
import id.zerocache.UiState
import id.zerocache.data.PhoneBooster
import id.zerocache.data.toReadableSize

@Composable
fun TurboTab(ui: UiState, vm: MainViewModel, perms: Permissions) {
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    val selectedUnused = remember { mutableStateListOf<String>() }
    val selectedLarge = remember { mutableStateListOf<String>() }

    // Saat antrean uninstall habis (dikerjakan MainScreen), kosongkan pilihan.
    LaunchedEffect(ui.uninstallQueue.isEmpty()) { if (ui.uninstallQueue.isEmpty()) selectedUnused.clear() }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { HealthCard(ui.health) }
        item {
            Button(
                onClick = { confirm = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF6D00), contentColor = Color.White),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🚀 FASTEST PHONE", fontSize = 22.sp, fontWeight = FontWeight.Black)
                    Text("Sampah · cache · paksa berhenti · batasi · animasi", fontSize = 12.sp)
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Mode agresif", fontWeight = FontWeight.Medium)
                    Text("Batasi baterai SEMUA app non-penting, bukan hanya yang jarang dipakai. Notifikasi app itu bisa telat.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = ui.aggressiveRestrict, onCheckedChange = vm::setAggressive)
            }
        }

        // ---------- Animasi kilat ----------
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("🎞 Animasi kilat (sekarang ${ui.animScale}x)", fontWeight = FontWeight.Bold)
                    Text("Efek paling terasa: buka/tutup app & pindah layar jadi 2x lebih cepat.", style = MaterialTheme.typography.bodySmall)
                    if (ui.canSetAnimation) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(1f to "Normal", 0.5f to "0.5x", 0f to "Mati").forEach { (v, l) ->
                                FilterChip(selected = ui.animScale == v, onClick = { vm.setAnimation(v) }, label = { Text(l) })
                            }
                        }
                    } else {
                        Text("Perlu izin sekali dari PC (USB debugging), jalankan:", style = MaterialTheme.typography.bodySmall)
                        Text(PhoneBooster.ADB_GRANT, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = {
                                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", PhoneBooster.ADB_GRANT))
                            }) { Text("Salin perintah") }
                            TextButton(onClick = { ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) {
                                Text("Opsi pengembang")
                            }
                        }
                    }
                }
            }
        }

        // ---------- App jarang dipakai ----------
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("💤 Tidak dibuka 30+ hari (${ui.unused.size})", fontWeight = FontWeight.Bold)
                    Text("App yang tidak dipakai tetap jalan di latar & makan RAM. Paling ampuh: uninstall.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!perms.usage) TextButton(onClick = { ctx.openUsageAccess() }) { Text("Butuh Akses penggunaan") }
            if (selectedUnused.isNotEmpty()) Button(
                onClick = { vm.queueUninstall(selectedUnused.toList()) },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text("Uninstall ${selectedUnused.size} app") }
        }
        items(ui.unused.take(50), key = { "u" + it.app.packageName }) { u ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = u.app.packageName in selectedUnused, onCheckedChange = {
                    if (it) selectedUnused += u.app.packageName else selectedUnused -= u.app.packageName
                })
                Column(Modifier.weight(1f)) {
                    Text(u.app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text((u.daysIdle?.let { "$it hari tidak dibuka" } ?: "Belum pernah dibuka") + " · ${u.app.totalBytes.toReadableSize()}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // ---------- File besar ----------
        item {
            Text("📦 File besar (≥100 MB)", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = vm::scanLargeFiles, enabled = !ui.largeScanning) { Text("Cari file besar") }
                if (ui.largeScanning) CircularProgressIndicator(Modifier.size(20.dp))
                if (selectedLarge.isNotEmpty()) Button(
                    onClick = {
                        vm.deleteFiles(ui.largeFiles.filter { it.absolutePath in selectedLarge })
                        selectedLarge.clear()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Hapus ${selectedLarge.size}") }
            }
        }
        items(ui.largeFiles, key = { "l" + it.absolutePath }) { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = f.absolutePath in selectedLarge, onCheckedChange = {
                    if (it) selectedLarge += f.absolutePath else selectedLarge -= f.absolutePath
                })
                Column(Modifier.weight(1f)) {
                    Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${f.length().toReadableSize()} · ${f.parent?.removePrefix("/storage/emulated/0")}",
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("🚀 FASTEST PHONE?") },
        text = {
            Text(
                "1. Hapus file sampah${if (perms.files) "" else " (dilewati: izin file belum ada)"}\n" +
                    "2. Hapus cache: " + (if (ui.fullDue) "TOTAL ${vm.cacheTargets(CleanScope.FULL).size} app (sudah waktunya, seminggu sekali)"
                        else "${vm.cacheTargets(CleanScope.QUICK).size} app yang baru dipakai & cache-nya besar") + "\n" +
                    "3. Paksa berhenti app non-penting yang baru dipakai\n" +
                    "4. Batasi baterai ${if (ui.aggressiveRestrict) "SEMUA app non-penting" else "${ui.unused.size} app yang jarang dipakai"}\n" +
                    "5. Animasi 0.5x${if (ui.canSetAnimation) "" else " (dilewati: perlu izin ADB)"}\n\n" +
                    "Chat, bank, e-wallet, ojol, keyboard & launcher tidak disentuh. Jangan sentuh layar sampai selesai.",
            )
        },
        confirmButton = { Button(onClick = { confirm = false; vm.fastestPhone(if (ui.fullDue) CleanScope.FULL else CleanScope.QUICK) }) { Text("Gas!") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Batal") } },
    )
}

@Composable
private fun HealthCard(h: PhoneBooster.Health?) {
    h ?: return
    val color = when { h.score >= 80 -> Color(0xFF2E7D32); h.score >= 55 -> Color(0xFFF9A825); else -> Color(0xFFC62828) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.15f))) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = { h.score / 100f }, modifier = Modifier.size(72.dp), color = color, strokeWidth = 7.dp)
                Text("${h.score}", fontSize = 24.sp, fontWeight = FontWeight.Black)
            }
            Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(when { h.score >= 80 -> "HP sehat & ringan"; h.score >= 55 -> "Mulai berat"; else -> "Berat banget" }, fontWeight = FontWeight.Bold)
                if (h.tips.isEmpty()) Text("Tidak ada masalah 🎉", style = MaterialTheme.typography.bodySmall)
                h.tips.take(3).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
