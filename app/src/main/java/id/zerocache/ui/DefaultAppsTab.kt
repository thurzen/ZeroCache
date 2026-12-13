package id.zerocache.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class DefaultHolder(val role: String, val pkg: String?, val label: String?)

/** Aplikasi mana yang menangani tiap jenis aksi tanpa menampilkan pilihan (status "default"). */
fun findDefaultHolders(ctx: Context): List<DefaultHolder> {
    val pm = ctx.packageManager
    val probes = listOf(
        "Browser" to Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
        "Launcher (layar utama)" to Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        "Telepon" to Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
        "SMS" to Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        "Email" to Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")),
        "Kamera" to Intent(MediaStore.ACTION_IMAGE_CAPTURE),
        "Galeri / foto" to Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/1.jpg"), "image/*"),
        "Pemutar video" to Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/1.mp4"), "video/*"),
        "Pemutar musik" to Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/1.mp3"), "audio/*"),
        "PDF" to Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/1.pdf"), "application/pdf"),
        "Peta" to Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")),
    )
    return probes.map { (role, intent) ->
        val ri = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        val pkg = ri?.activityInfo?.packageName
        // "android" = pemilih aplikasi (belum ada default).
        if (pkg == null || pkg == "android" || pkg.contains("resolver")) DefaultHolder(role, null, null)
        else DefaultHolder(role, pkg, ri!!.loadLabel(pm).toString())
    }
}

@Composable
fun DefaultAppsTab(tick: Int) {
    val ctx = LocalContext.current
    val holders = remember(tick) { findDefaultHolders(ctx) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Reset default: buka Info Aplikasi → \"Buka secara default\" / \"Setel sebagai default\" → Hapus default.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                FilledTonalButton(onClick = { ctx.openDefaultAppsSettings() }) { Text("Buka pengaturan Aplikasi default") }
            }
        }
        items(holders) { h ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.role, fontWeight = FontWeight.Bold)
                        Text(h.label ?: "Belum ada default (selalu tanya)", style = MaterialTheme.typography.bodySmall)
                    }
                    if (h.pkg != null) OutlinedButton(onClick = { ctx.openAppInfo(h.pkg) }) { Text("Reset") }
                }
            }
        }
    }
}
