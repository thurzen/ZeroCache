package id.zerocache.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class CleanProgress(
    val running: Boolean = false,
    val stage: String = "",
    val currentApp: String = "",
    val index: Int = 0,
    val total: Int = 0,
    val appsCleaned: Int = 0,
    val appsSkipped: Int = 0,
    val appsRestricted: Int = 0,
    val filesDeleted: Int = 0,
    val log: List<String> = emptyList(),
)

/** Status bersama antara UI dan AccessibilityService. */
object CleanController {
    private val _progress = MutableStateFlow(CleanProgress())
    val progress: StateFlow<CleanProgress> = _progress

    @Volatile var stopRequested = false
        private set

    fun reset(stage: String) { stopRequested = false; _progress.value = CleanProgress(running = true, stage = stage) }
    fun update(block: (CleanProgress) -> CleanProgress) = _progress.update(block)
    fun log(line: String) = _progress.update { it.copy(log = (listOf(line) + it.log).take(200)) }
    fun requestStop() { stopRequested = true; log("⛔ Stop darurat ditekan") }
    fun finish() = _progress.update { it.copy(running = false, stage = "Selesai", currentApp = "") }
}
