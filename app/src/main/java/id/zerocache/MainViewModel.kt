package id.zerocache

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import id.zerocache.data.AppEntry
import id.zerocache.data.CleanHistory
import id.zerocache.data.CleanRecord
import id.zerocache.data.JunkItem
import id.zerocache.data.PhoneBooster
import id.zerocache.service.Target
import java.io.File
import id.zerocache.data.StorageScanner
import id.zerocache.data.StorageSummary
import id.zerocache.service.CleanController
import id.zerocache.service.HarshCleanerAccessibilityService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** QUICK = hanya app yang baru dipakai & cache-nya besar (harian). FULL = semua app (seminggu sekali). */
enum class CleanScope { QUICK, FULL }

const val QUICK_RECENT_DAYS = 3
const val QUICK_MIN_CACHE = 20L * 1024 * 1024
const val QUICK_MAX_APPS = 20
const val FULL_EVERY_DAYS = 7

enum class SortBy(val label: String) { CACHE("Cache"), DATA("Data"), TOTAL("Total") }

data class UiState(
    val summary: StorageSummary? = null,
    val apps: List<AppEntry> = emptyList(),
    val loadingApps: Boolean = false,
    val showSystem: Boolean = false,
    val sortBy: SortBy = SortBy.CACHE,
    val forceStopFirst: Boolean = false,
    val junk: List<JunkItem> = emptyList(),
    val junkScanning: Boolean = false,
    val junkScanned: Int = 0,
    val message: String? = null,
    val unused: List<PhoneBooster.UnusedApp> = emptyList(),
    val health: PhoneBooster.Health? = null,
    val largeFiles: List<File> = emptyList(),
    val largeScanning: Boolean = false,
    val animScale: Float = 1f,
    val canSetAnimation: Boolean = false,
    val aggressiveRestrict: Boolean = false,
    val uninstallQueue: List<String> = emptyList(),
    /** Paket yang dibuka dalam [QUICK_RECENT_DAYS] hari terakhir (butuh Akses penggunaan). */
    val recentPkgs: Set<String> = emptySet(),
    /** Waktu Bersih Total terakhir, 0 = belum pernah. */
    val lastFullClean: Long = 0L,
) {
    val visibleApps: List<AppEntry>
        get() = apps.filter { showSystem || !it.isSystem }.sortedByDescending {
            when (sortBy) { SortBy.CACHE -> it.cacheBytes; SortBy.DATA -> it.dataBytes; SortBy.TOTAL -> it.totalBytes }
        }
    /** Target Bersih Cepat: baru dipakai, cache ≥20 MB, maksimal 20 app terbesar. */
    val quickApps: List<AppEntry>
        get() = apps.filter { (showSystem || !it.isSystem) && it.packageName in recentPkgs && it.cacheBytes >= QUICK_MIN_CACHE }
            .sortedByDescending { it.cacheBytes }.take(QUICK_MAX_APPS)
    /** Target Bersih Total: semua app yang punya cache. */
    val fullApps: List<AppEntry>
        get() = apps.filter { (showSystem || !it.isSystem) && it.cacheBytes > 0 }.sortedByDescending { it.cacheBytes }
    /** Hari sejak Bersih Total terakhir, null = belum pernah. */
    val daysSinceFull: Int?
        get() = if (lastFullClean == 0L) null else ((System.currentTimeMillis() - lastFullClean) / 86_400_000L).toInt()
    val fullDue: Boolean get() = (daysSinceFull ?: Int.MAX_VALUE) >= FULL_EVERY_DAYS
    val estimatedJunkBytes: Long get() = apps.filter { !it.isSystem }.sumOf { it.cacheBytes } + junk.sumOf { it.bytes }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val scanner = StorageScanner(app)
    val booster = PhoneBooster(app)
    private val history = CleanHistory(app)
    private val prefs = app.getSharedPreferences("ui", 0)

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()
    val progress = CleanController.progress
    val records = history.records.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var cleanJob: Job? = null

    fun refresh() = viewModelScope.launch {
        _ui.update { it.copy(loadingApps = true, summary = scanner.summary()) }
        val apps = scanner.scanApps()
        val usage = scanner.hasUsageAccess()
        val unused = if (usage) booster.unusedApps(apps) else emptyList()
        val cutoff = System.currentTimeMillis() - QUICK_RECENT_DAYS * 86_400_000L
        val recent = if (usage) booster.lastUsedMap().filterValues { it >= cutoff }.keys else emptySet()
        val lastFull = prefs.getLong("last_full_clean", 0L)
        val anim = booster.animationScale()
        _ui.update { s ->
            s.copy(
                apps = apps, loadingApps = false, unused = unused, animScale = anim, recentPkgs = recent, lastFullClean = lastFull,
                canSetAnimation = booster.canWriteSecureSettings(),
                health = booster.health(s.summary, apps, s.junk.sumOf { it.bytes }, unused.size, anim,
                    daysSinceFull = if (lastFull == 0L) null else ((System.currentTimeMillis() - lastFull) / 86_400_000L).toInt()),
            )
        }
    }

    fun toast(msg: String) = _ui.update { it.copy(message = msg) }
    fun record(bytes: Long, files: Int) = viewModelScope.launch {
        if (files > 0) history.add(CleanRecord(System.currentTimeMillis(), bytes, 0, files))
        refresh()
    }

    fun setAggressive(v: Boolean) = _ui.update { it.copy(aggressiveRestrict = v) }

    fun setAnimation(scale: Float) {
        val ok = booster.setAnimationScale(scale)
        _ui.update { it.copy(animScale = booster.animationScale(), message = if (ok) "Animasi diubah ke ${scale}x" else "Izin belum diberikan lewat ADB") }
    }

    fun scanLargeFiles() {
        if (!scanner.hasAllFilesAccess()) { _ui.update { it.copy(message = "Beri izin \"Akses kelola semua file\" dulu") }; return }
        viewModelScope.launch {
            _ui.update { it.copy(largeScanning = true) }
            val files = booster.largeFiles()
            _ui.update { it.copy(largeFiles = files, largeScanning = false) }
        }
    }

    fun deleteFiles(files: List<File>) = viewModelScope.launch {
        val (count, bytes) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            var n = 0; var b = 0L
            files.forEach { f -> val len = f.length(); if (f.delete()) { n++; b += len } }
            n to b
        }
        if (count > 0) history.add(CleanRecord(System.currentTimeMillis(), bytes, 0, count))
        _ui.update { s -> s.copy(largeFiles = s.largeFiles.filter { it.exists() }, message = "$count file besar dihapus") }
        refresh()
    }

    /** Antrean uninstall: UI membuka dialog uninstall sistem satu per satu. */
    fun queueUninstall(pkgs: List<String>) = _ui.update { it.copy(uninstallQueue = pkgs) }
    fun popUninstall() = _ui.update { it.copy(uninstallQueue = it.uninstallQueue.drop(1)) }

    /**
     * FASTEST PHONE: hapus sampah → hapus cache (Cepat, atau Total kalau sudah 7+ hari) →
     * paksa berhenti app non-penting yang baru dipakai → batasi baterai app yang tidak dipakai 30+ hari
     * (atau semua non-penting kalau mode agresif) → animasi 0.5x.
     */
    fun fastestPhone(scope: CleanScope) {
        val s = _ui.value
        val unusedPkgs = s.unused.mapTo(HashSet()) { it.app.packageName }
        val clearPkgs = cacheTargets(scope).mapTo(HashSet()) { it.packageName }
        val targets = s.apps.filter { !it.isSystem }.sortedByDescending { it.cacheBytes }.mapNotNull { a ->
            val important = booster.isImportant(a.packageName)
            val clear = a.packageName in clearPkgs
            val restrict = !important && (s.aggressiveRestrict || a.packageName in unusedPkgs)
            // App yang tidak dibuka beberapa hari biasanya memang tidak berjalan; tidak perlu dipaksa berhenti.
            val stop = !important && a.packageName in s.recentPkgs
            if (!clear && !restrict && !stop) null else Target(a.packageName, a.label, clear, stop, restrict)
        }
        val started = runSession(targets, withJunk = true) {
            if (booster.canWriteSecureSettings() && booster.animationScale() > 0.5f) {
                booster.setAnimationScale(0.5f); CleanController.log("🎞 Animasi dipercepat ke 0.5x")
            }
        }
        if (started && scope == CleanScope.FULL) markFullClean()
    }

    fun setShowSystem(v: Boolean) = _ui.update { it.copy(showSystem = v) }
    fun setSort(v: SortBy) = _ui.update { it.copy(sortBy = v) }
    fun setForceStop(v: Boolean) = _ui.update { it.copy(forceStopFirst = v) }
    fun consumeMessage() = _ui.update { it.copy(message = null) }
    fun clearHistory() = viewModelScope.launch { history.clear() }
    /** Stop darurat: service berhenti setelah langkah yang sedang berjalan; riwayat tetap disimpan. */
    fun stop() = CleanController.requestStop()

    fun scanJunk() {
        if (!scanner.hasAllFilesAccess()) { _ui.update { it.copy(message = "Beri izin \"Akses kelola semua file\" dulu") }; return }
        viewModelScope.launch {
            _ui.update { it.copy(junkScanning = true, junkScanned = 0) }
            val items = scanner.scanJunk { n -> _ui.update { it.copy(junkScanned = n) } }
            _ui.update { it.copy(junk = items, junkScanning = false) }
        }
    }

    fun deleteJunkOnly() { runSession(targets = emptyList(), withJunk = true) }

    /** Daftar app yang cache-nya dihapus untuk mode ini. Tanpa Akses penggunaan ukuran cache tak terbaca, jadi semua app. */
    fun cacheTargets(scope: CleanScope): List<AppEntry> {
        val s = _ui.value
        if (!scanner.hasUsageAccess()) return s.apps.filter { s.showSystem || !it.isSystem }
        return if (scope == CleanScope.QUICK) s.quickApps else s.fullApps
    }

    private fun markFullClean() {
        val now = System.currentTimeMillis()
        prefs.edit().putLong("last_full_clean", now).apply()
        _ui.update { it.copy(lastFullClean = now) }
    }

    /** Hapus file sampah, lalu hapus cache app sesuai mode (opsional paksa berhenti dulu). */
    fun harshClean(scope: CleanScope) {
        val s = _ui.value
        val targets = cacheTargets(scope)
        if (targets.isEmpty()) {
            _ui.update { it.copy(message = "Tidak ada app yang baru dipakai dengan cache ≥20 MB. Sudah bersih!") }
            if (scope == CleanScope.QUICK) deleteJunkOnly()
            return
        }
        val started = runSession(targets.map { Target(it.packageName, it.label, forceStop = s.forceStopFirst) }, withJunk = true)
        if (started && scope == CleanScope.FULL) markFullClean()
    }

    fun cleanOne(app: AppEntry) { runSession(listOf(Target(app.packageName, app.label, forceStop = _ui.value.forceStopFirst)), withJunk = false) }

    /** @return false kalau sesi tidak dimulai (masih berjalan / Aksesibilitas mati). */
    private fun runSession(targets: List<Target>, withJunk: Boolean, after: () -> Unit = {}): Boolean {
        if (CleanController.progress.value.running) return false
        if (targets.isNotEmpty() && !HarshCleanerAccessibilityService.isEnabled) {
            _ui.update { it.copy(message = "Nyalakan layanan Aksesibilitas ZeroCache dulu") }; return false
        }
        cleanJob = viewModelScope.launch {
            val usedBefore = scanner.summary().usedBytes
            CleanController.reset("Memindai file sampah")
            var files = 0
            if (withJunk && scanner.hasAllFilesAccess()) {
                val junk = _ui.value.junk.ifEmpty { scanner.scanJunk() }
                CleanController.update { it.copy(stage = "Menghapus ${junk.size} item sampah") }
                files = scanner.deleteJunk(junk) { f, _ -> CleanController.update { p -> p.copy(filesDeleted = f) } }.first
                CleanController.log("🗑 $files file sampah dihapus")
                _ui.update { it.copy(junk = emptyList()) }
            }
            if (targets.isNotEmpty() && !CleanController.stopRequested) {
                HarshCleanerAccessibilityService.start(targets)
                CleanController.progress.first { !it.running }
            } else {
                CleanController.finish()
            }
            after()
            val freed = (usedBefore - scanner.summary().usedBytes).coerceAtLeast(0)
            val p = CleanController.progress.value
            history.add(CleanRecord(System.currentTimeMillis(), freed, p.appsCleaned, files))
            refresh()
        }
        return true
    }
}
