package id.zerocache.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import id.zerocache.Permissions

@Composable
fun OnboardingScreen(perms: Permissions, onDone: () -> Unit) {
    val ctx = LocalContext.current
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("⚡ ZeroCache", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text("Pembersih cache satu tap. Gratis, tanpa iklan, open source.", style = MaterialTheme.typography.bodyLarge)

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(16.dp)) {
                    Text("🔒 Privasi 100% offline", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "ZeroCache tidak punya izin INTERNET. Android sendiri memblokir semua koneksi jaringan dari aplikasi ini, " +
                            "jadi tidak ada data, iklan, atau pelacak yang bisa keluar dari HP-mu. Cek sendiri di Info Aplikasi → Izin.",
                    )
                }
            }

            PermissionCard(
                title = "1. Akses penggunaan",
                why = "Untuk membaca ukuran cache & data tiap aplikasi, supaya bisa diurutkan dari yang terbesar.",
                granted = perms.usage, onGrant = { ctx.openUsageAccess() },
            )
            PermissionCard(
                title = "2. Layanan Aksesibilitas",
                why = "Untuk menekan tombol \"Hapus cache\" dan \"Paksa berhenti\" di Pengaturan secara otomatis. " +
                    "Hanya dipakai saat kamu menekan Harsh Clean.\n\nAndroid 13+: kalau muncul \"Setelan terbatas\", buka Info Aplikasi ZeroCache → menu ⋮ → Izinkan setelan terbatas.",
                granted = perms.accessibility, onGrant = { ctx.openAccessibility() },
            )
            PermissionCard(
                title = "3. Akses kelola semua file (opsional)",
                why = "Untuk memindai dan menghapus file sampah: .cache, .tmp, .log, .exo, thumbnail, folder kosong, dan sisa app yang sudah dihapus.",
                granted = perms.files, onGrant = { ctx.openAllFilesAccess() },
            )

            Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                Text(if (perms.usage && perms.accessibility) "Mulai" else "Lanjut (izin bisa diberikan nanti)")
            }
        }
    }
}

@Composable
private fun PermissionCard(title: String, why: String, granted: Boolean, onGrant: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(if (granted) "✅ Aktif" else "⚠️ Belum")
            }
            Text(why, style = MaterialTheme.typography.bodyMedium)
            if (!granted) FilledTonalButton(onClick = onGrant) { Text("Berikan izin") }
        }
    }
}
