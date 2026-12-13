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
) {
    val visibleApps: List<AppEntry>
        get() = apps.filter { showSystem || !it.isSystem }.sortedByDescending {
            when (sortBy) { SortBy.CACHE -> it.cacheBytes; SortBy.DATA -> it.dataBytes; SortBy.TOTAL -> it.totalBytes }
        }
    val estimatedJunkBytes: Long get() = apps.filter { !it.isSystem }.sumOf { it.cacheBytes } + junk.sumOf { it.bytes }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val scanner = StorageScanner(app)
    val booster = PhoneBooster(app)
    private val history = CleanHistory(app)

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()
    val progress = CleanController.progress
    val records = history.records.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var cleanJob: Job? = null

    fun refresh() = viewModelScope.launch {
        _ui.update { it.copy(loadingApps = true, summary = scanner.summary()) }
        val apps = scanner.scanApps()
        val unused = if (scanner.hasUsageAccess()) booster.unusedApps(apps) else emptyList()
        val anim = booster.animationScale()
        _ui.update { s ->
            s.copy(
                apps = apps, loadingApps = false, unused = unused, animScale = anim,
                canSetAnimation = booster.canWriteSecureSettings(),
                health = booster.health(s.summary, apps, s.junk.sumOf { it.bytes }, unused.size, anim),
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
     * FASTEST PHONE: hapus sampah → hapus cache semua app → paksa berhenti app non-penting →
     * batasi baterai app yang tidak dipakai 30+ hari (atau semua non-penting kalau mode agresif) → animasi 0.5x.
     */
    fun fastestPhone() {
        val s = _ui.value
        val unusedPkgs = s.unused.mapTo(HashSet()) { it.app.packageName }
        val measured = scanner.hasUsageAccess()
        val targets = s.apps.filter { !it.isSystem }.sortedByDescending { it.cacheBytes }.mapNotNull { a ->
            val important = booster.isImportant(a.packageName)
            val clear = !measured || a.cacheBytes > 0
            val restrict = !important && (s.aggressiveRestrict || a.packageName in unusedPkgs)
            val stop = !important
            if (!clear && !restrict && !stop) null else Target(a.packageName, a.label, clear, stop, restrict)
        }
        runSession(targets, withJunk = true) {
            if (booster.canWriteSecureSettings() && booster.animationScale() > 0.5f) {
                booster.setAnimationScale(0.5f); CleanController.log("🎞 Animasi dipercepat ke 0.5x")
            }
        }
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

    fun deleteJunkOnly() = runSession(targets = emptyList(), withJunk = true)

    /** HARSH CLEAN ALL: hapus file sampah, lalu hapus cache semua app (opsional paksa berhenti dulu). */
    fun harshCleanAll() {
        val s = _ui.value
        val pool = s.apps.filter { s.showSystem || !it.isSystem }
        val targets = if (scanner.hasUsageAccess()) pool.filter { it.cacheBytes > 0 }.sortedByDescending { it.cacheBytes } else pool
        runSession(targets.map { Target(it.packageName, it.label, forceStop = s.forceStopFirst) }, withJunk = true)
    }

    fun cleanOne(app: AppEntry) = runSession(listOf(Target(app.packageName, app.label, forceStop = _ui.value.forceStopFirst)), withJunk = false)

    private fun runSession(targets: List<Target>, withJunk: Boolean, after: () -> Unit = {}) {
        if (CleanController.progress.value.running) return
        if (targets.isNotEmpty() && !HarshCleanerAccessibilityService.isEnabled) {
            _ui.update { it.copy(message = "Nyalakan layanan Aksesibilitas ZeroCache dulu") }; return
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
    }
}
