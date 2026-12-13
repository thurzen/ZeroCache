package id.zerocache.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import id.zerocache.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Otomatisasi Pengaturan → Info Aplikasi untuk tiap paket:
 *   (opsional) Paksa berhenti → konfirmasi
 *   Penyimpanan & cache → Hapus cache  (Xiaomi/HyperOS: Hapus data → Hapus cache → OK)
 *
 * Teks tombol dicocokkan PERSIS (tanpa beda huruf besar/kecil), jadi "Hapus data"/"Clear storage"
 * tidak pernah tertekan sebagai pengganti "Hapus cache".
 */
data class Target(
    val packageName: String,
    val label: String,
    val clearCache: Boolean = true,
    val forceStop: Boolean = false,
    val restrict: Boolean = false,
)

class HarshCleanerAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: HarshCleanerAccessibilityService? = null
            private set
        val isEnabled get() = instance != null

        /** Mulai otomatisasi. Tiap target bisa: paksa berhenti, hapus cache, dan/atau batasi baterai. */
        fun start(targets: List<Target>): Boolean {
            val s = instance ?: return false
            s.runBatch(targets)
            return true
        }

        // --- Label tombol lintas vendor & bahasa (EN/ID). Tambah di sini kalau HP-mu memakai teks lain. ---
        val STORAGE = listOf(
            "Storage & cache", "Storage and cache", "Storage", "Storage usage", "Storage & memory",   // AOSP, Pixel, Samsung, Oppo, Vivo
            "Penyimpanan & cache", "Penyimpanan dan cache", "Penyimpanan", "Penggunaan penyimpanan",
            "Penyimpanan & memori", "Memori", "Ruang penyimpanan",
        )
        val CLEAR_CACHE = listOf(
            "Clear cache", "Clear Cache", "Delete cache", "Clear cached data",
            "Hapus cache", "Hapus Cache", "Bersihkan cache", "Hapus memori cache", "Kosongkan cache",
            "Hapus tembolok", "Hapus data cache", "Hapus cache aplikasi",
        )
        val MIUI_CLEAR_DATA = listOf("Clear data", "Hapus data", "Bersihkan data", "Manage space", "Kelola ruang")
        val FORCE_STOP = listOf(
            "Force stop", "Force Stop", "FORCE STOP",
            "Paksa berhenti", "Paksa Berhenti", "Hentikan paksa", "Paksa henti", "Paksa hentikan", "Stop paksa",
        )
        val CONFIRM = listOf(
            "OK", "Ok", "Yes", "Ya", "Force stop", "Paksa berhenti", "Hentikan paksa", "Hentikan",
            "Clear cache", "Hapus cache", "Confirm", "Konfirmasi", "Delete", "Hapus",
        )
        val BATTERY = listOf(
            "Battery", "App battery usage", "Battery usage", "Battery optimisation", "Battery optimization",
            "Baterai", "Penggunaan baterai aplikasi", "Penggunaan baterai", "Pengoptimalan baterai", "Penghemat baterai",
        )
        val RESTRICTED = listOf("Restricted", "Restrict", "Restrict background activity", "Dibatasi", "Batasi", "Terbatas",
            "Batasi aktivitas latar belakang", "Batasi latar belakang")
        private val SETTINGS_HINTS = listOf("settings", "securitycenter", "permissioncontroller", "iqoo.secure", "oplus", "coloros")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var batch: Job? = null
    private var overlay: LinearLayout? = null
    private var overlayJob: Job? = null

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { cleanup(); return super.onUnbind(intent) }
    override fun onDestroy() { cleanup(); super.onDestroy() }
    override fun onInterrupt() {}
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* polling di bawah lebih andal antar-vendor */ }

    private fun cleanup() { instance = null; batch?.cancel(); hideOverlay(); scope.cancel() }

    private fun runBatch(targets: List<Target>) {
        batch?.cancel()
        batch = scope.launch {
            CleanController.update { it.copy(stage = "Mengoptimalkan aplikasi", total = targets.size, index = 0) }
            showOverlay()
            for ((i, t) in targets.withIndex()) {
                if (CleanController.stopRequested) break
                val pkg = t.packageName; val label = t.label
                CleanController.update { it.copy(index = i + 1, currentApp = label) }
                if (t.forceStop) forceStop(pkg)
                if (CleanController.stopRequested) break
                if (t.clearCache) when (clearCache(pkg)) {
                    Result.DONE -> { CleanController.update { it.copy(appsCleaned = it.appsCleaned + 1) }; CleanController.log("✓ $label") }
                    Result.ALREADY_EMPTY -> CleanController.log("· $label (cache sudah kosong)")
                    Result.NOT_FOUND -> { CleanController.update { it.copy(appsSkipped = it.appsSkipped + 1) }; CleanController.log("✗ $label (tombol cache tidak ditemukan)") }
                }
                if (CleanController.stopRequested) break
                if (t.restrict) {
                    if (restrictBattery(pkg)) { CleanController.update { it.copy(appsRestricted = it.appsRestricted + 1) }; CleanController.log("⛔ $label dibatasi") }
                    else CleanController.log("· $label (opsi Dibatasi tidak ada)")
                }
            }
            hideOverlay()
            performGlobalAction(GLOBAL_ACTION_HOME)
            delay(300)
            CleanController.finish()
            startActivity(Intent(this@HarshCleanerAccessibilityService, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    private enum class Result { DONE, ALREADY_EMPTY, NOT_FOUND }

    // ---------------- langkah-langkah ----------------

    private suspend fun forceStop(pkg: String) {
        openAppInfo(pkg)
        val btn = waitFor(FORCE_STOP, timeoutMs = 2500) ?: return
        if (!btn.isEnabled) return                          // app memang tidak berjalan
        if (!click(btn)) return
        val ok = waitFor(CONFIRM, timeoutMs = 1500, requireEnabled = true, preferDialog = true)
        if (ok != null) click(ok)
        delay(150)
    }

    /** Info Aplikasi → Baterai → Dibatasi. Mengembalikan true kalau berhasil (atau sudah dibatasi). */
    private suspend fun restrictBattery(pkg: String): Boolean {
        openAppInfo(pkg)
        val deadline = System.currentTimeMillis() + 5000
        var scrolls = 0
        while (System.currentTimeMillis() < deadline && !CleanController.stopRequested) {
            val root = settingsRoot()
            if (root != null) {
                val target = find(root, RESTRICTED)
                if (target != null && target.isEnabled) {
                    if (target.isChecked || target.parent?.isChecked == true) return true
                    click(target)
                    waitFor(CONFIRM + RESTRICTED, timeoutMs = 900, requireEnabled = true, preferDialog = true)?.let { click(it) }
                    delay(120)
                    return true
                }
                val via = find(root, BATTERY)
                when {
                    via != null && via.isEnabled && click(via) -> delay(350)
                    scrolls < 4 && scrollForward(root) -> { scrolls++; delay(200) }
                }
            }
            delay(120)
        }
        return false
    }

    private suspend fun clearCache(pkg: String): Result {
        openAppInfo(pkg)
        val deadline = System.currentTimeMillis() + 5000
        var scrolls = 0
        var usedMiuiPath = false
        while (System.currentTimeMillis() < deadline && !CleanController.stopRequested) {
            val root = settingsRoot()
            if (root != null) {
                val target = find(root, CLEAR_CACHE)
                if (target != null) {
                    if (!target.isEnabled) return Result.ALREADY_EMPTY
                    click(target)
                    // Beberapa vendor (Xiaomi, Oppo) minta konfirmasi.
                    waitFor(CONFIRM, timeoutMs = if (usedMiuiPath) 1500 else 700, requireEnabled = true, preferDialog = true)
                        ?.let { click(it) }
                    delay(120)
                    return Result.DONE
                }
                val via = find(root, STORAGE)
                when {
                    via != null && via.isEnabled && click(via) -> delay(350)
                    !usedMiuiPath && find(root, MIUI_CLEAR_DATA)?.let { it.isEnabled && click(it) } == true -> { usedMiuiPath = true; delay(350) }
                    scrolls < 4 && scrollForward(root) -> { scrolls++; delay(200) }
                }
            }
            delay(120)
        }
        return Result.NOT_FOUND
    }

    private suspend fun openAppInfo(pkg: String) {
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or
                Intent.FLAG_ACTIVITY_NO_HISTORY or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        runCatching { startActivity(i) }
        delay(380)
    }

    // ---------------- helper node ----------------

    private fun settingsRoot(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        return if (pkg == packageName) null else root
    }

    private suspend fun waitFor(
        labels: List<String>, timeoutMs: Long, requireEnabled: Boolean = false, preferDialog: Boolean = false,
    ): AccessibilityNodeInfo? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end && !CleanController.stopRequested) {
            // Dialog konfirmasi biasanya jendela teratas; telusuri semua jendela dari atas.
            val roots = if (preferDialog) windows.sortedByDescending { it.layer }.mapNotNull { it.root }
                .filter { it.packageName?.toString() != packageName } else listOfNotNull(settingsRoot())
            for (r in roots) {
                val n = find(r, labels)
                if (n != null && (!requireEnabled || n.isEnabled)) return n
            }
            delay(90)
        }
        return null
    }

    private fun find(root: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        for (label in labels) {
            val hits = root.findAccessibilityNodeInfosByText(label) ?: continue
            for (n in hits) {
                val text = (n.text ?: n.contentDescription)?.toString()?.trim() ?: continue
                if (text.equals(label, ignoreCase = true)) return n
            }
        }
        return null
    }

    private fun click(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        repeat(6) {
            val c = cur ?: return false
            if (c.isClickable) return c.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            cur = c.parent
        }
        return false
    }

    private fun scrollForward(node: AccessibilityNodeInfo?): Boolean {
        node ?: return false
        if (node.isScrollable && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
        for (i in 0 until node.childCount) if (scrollForward(node.getChild(i))) return true
        return false
    }

    // ---------------- overlay progres + Stop Darurat ----------------
    // TYPE_ACCESSIBILITY_OVERLAY tidak butuh izin "tampil di atas aplikasi lain".

    private fun showOverlay() {
        if (overlay != null) return
        val wm = getSystemService(WindowManager::class.java)
        val info = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f }
        val stop = Button(this).apply {
            text = "STOP"
            setBackgroundColor(Color.parseColor("#D32F2F")); setTextColor(Color.WHITE)
            setOnClickListener { CleanController.requestStop() }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#E6121212"))
            setPadding(32, 24, 24, 24)
            addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            addView(stop)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM }
        runCatching { wm.addView(bar, lp); overlay = bar }
        overlayJob = scope.launch {
            CleanController.progress.collectLatest { p ->
                info.text = "⚡ ZeroCache ${p.index}/${p.total}\n${p.currentApp}"
            }
        }
    }

    private fun hideOverlay() {
        overlayJob?.cancel(); overlayJob = null
        overlay?.let { v -> runCatching { getSystemService(WindowManager::class.java).removeView(v) } }
        overlay = null
    }
}
