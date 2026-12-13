package id.zerocache.data

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Environment
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Fitur "bikin HP ringan" di luar hapus cache:
 * - daftar aplikasi penting yang tidak boleh dibatasi,
 * - aplikasi yang jarang/tidak pernah dibuka (kandidat uninstall / dibatasi),
 * - file besar,
 * - skor kesehatan HP,
 * - animasi sistem dipercepat (butuh izin WRITE_SECURE_SETTINGS sekali lewat ADB).
 */
class PhoneBooster(private val context: Context) {

    companion object {
        /** Tidak pernah dipaksa berhenti / dibatasi: chat, telepon, bank & e-wallet, ojol, autentikator, keyboard, launcher. */
        val IMPORTANT_PACKAGES = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web",
            "org.thunderdog.challegram", "jp.naver.line.android", "org.thoughtcrime.securesms", "com.facebook.orca",
            "com.discord", "com.viber.voip", "com.skype.raider", "com.microsoft.teams", "us.zoom.videomeetings",
            "com.google.android.gm", "com.google.android.apps.messaging", "com.google.android.dialer",
            "com.google.android.apps.authenticator2", "com.azure.authenticator", "com.google.android.apps.maps",
            "com.gojek.app", "com.grabtaxi.passenger", "id.dana", "ovo.id", "com.bca", "id.bmri.livin",
            "id.co.bri.brimo", "src.com.bni", "com.bankjago.app", "com.btpn.dc", "com.bsm.activity",
            "com.shopee.id", "com.tokopedia.tkpd",
        )
        private val IMPORTANT_KEYWORDS = listOf("messag", "dialer", "contacts", "telephony", "sms", "mms", "inputmethod",
            "keyboard", "launcher", "deskclock", "clock", "bank", "wallet", "authenticator")

        const val ADB_GRANT = "adb shell pm grant id.zerocache android.permission.WRITE_SECURE_SETTINGS"
        private val ANIM_KEYS = listOf(
            Settings.Global.WINDOW_ANIMATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.ANIMATOR_DURATION_SCALE,
        )
    }

    private val pm = context.packageManager

    fun isImportant(pkg: String): Boolean {
        if (pkg in IMPORTANT_PACKAGES) return true
        val lower = pkg.lowercase()
        if (IMPORTANT_KEYWORDS.any { it in lower }) return true
        val ime = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        if (ime != null && ime.startsWith("$pkg/")) return true
        val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        return home?.activityInfo?.packageName == pkg
    }

    /** Waktu terakhir dibuka tiap paket dalam ~1 tahun terakhir (butuh Akses penggunaan). */
    fun lastUsedMap(): Map<String, Long> {
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val end = System.currentTimeMillis()
        val start = end - TimeUnit.DAYS.toMillis(365)
        return runCatching { usm.queryAndAggregateUsageStats(start, end).mapValues { it.value.lastTimeUsed } }.getOrDefault(emptyMap())
    }

    data class UnusedApp(val app: AppEntry, val daysIdle: Int?)   // null = tidak pernah tercatat dibuka

    /** Aplikasi user yang tidak dibuka >= [days] hari, bukan aplikasi penting. Diurutkan dari ukuran terbesar. */
    fun unusedApps(apps: List<AppEntry>, days: Int = 30): List<UnusedApp> {
        val last = lastUsedMap()
        val now = System.currentTimeMillis()
        val installTime = { pkg: String -> runCatching { pm.getPackageInfo(pkg, 0).firstInstallTime }.getOrDefault(0L) }
        return apps.asSequence()
            .filter { !it.isSystem && !isImportant(it.packageName) }
            .mapNotNull { app ->
                val used = last[app.packageName]?.takeIf { it > 0 }
                val idleDays = used?.let { TimeUnit.MILLISECONDS.toDays(now - it).toInt() }
                val installedDays = TimeUnit.MILLISECONDS.toDays(now - installTime(app.packageName)).toInt()
                when {
                    idleDays != null && idleDays >= days -> UnusedApp(app, idleDays)
                    idleDays == null && installedDays >= days -> UnusedApp(app, null)
                    else -> null
                }
            }
            .sortedByDescending { it.app.totalBytes }
            .toList()
    }

    /** File >= [minBytes] di penyimpanan bersama (tanpa Android/), terbesar dulu. */
    suspend fun largeFiles(minBytes: Long = 100L * 1024 * 1024, limit: Int = 100): List<File> = withContext(Dispatchers.IO) {
        val root = Environment.getExternalStorageDirectory()
        root.walkTopDown()
            .onEnter { !(it.parentFile == root && it.name == "Android") }
            .filter { it.isFile && it.length() >= minBytes }
            .sortedByDescending { it.length() }
            .take(limit)
            .toList()
    }

    // ---------- Skor kesehatan ----------

    data class Health(val score: Int, val tips: List<String>)

    fun health(summary: StorageSummary?, apps: List<AppEntry>, junkBytes: Long, unusedCount: Int, animScale: Float?, daysSinceFull: Int? = null): Health {
        var score = 100
        val tips = mutableListOf<String>()
        summary?.let {
            val freePct = it.freeBytes * 100.0 / it.totalBytes.coerceAtLeast(1)
            when {
                freePct < 10 -> { score -= 35; tips += "Ruang kosong tinggal ${freePct.toInt()}%. Di bawah 10–15%, HP jadi jauh lebih lemot." }
                freePct < 20 -> { score -= 15; tips += "Ruang kosong ${freePct.toInt()}%. Usahakan di atas 20%." }
            }
        }
        val cache = apps.filter { !it.isSystem }.sumOf { it.cacheBytes } + junkBytes
        val gb = cache / (1024.0 * 1024 * 1024)
        if (gb > 1) { score -= minOf(25, (gb * 6).toInt()); tips += "Cache & sampah ${cache.toReadableSize()}. Tekan FASTEST PHONE." }
        if (daysSinceFull == null || daysSinceFull >= 7) {
            score -= 5
            tips += if (daysSinceFull == null) "Belum pernah Bersih Total. Lakukan seminggu sekali." else "Sudah $daysSinceFull hari sejak Bersih Total terakhir."
        }
        if (unusedCount > 0) { score -= minOf(20, unusedCount * 2); tips += "$unusedCount aplikasi tidak dibuka 30+ hari. Uninstall atau batasi." }
        if (animScale == null || animScale >= 1f) { score -= 5; tips += "Animasi masih 1x. Ubah ke 0.5x supaya buka-tutup app terasa 2x lebih cepat." }
        return Health(score.coerceIn(0, 100), tips)
    }

    // ---------- Animasi ----------

    fun canWriteSecureSettings(): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun animationScale(): Float = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

    /** 1f normal, 0.5f cepat, 0f mati. Butuh izin dari [ADB_GRANT]. */
    fun setAnimationScale(scale: Float): Boolean = runCatching {
        ANIM_KEYS.forEach { Settings.Global.putFloat(context.contentResolver, it, scale) }
        true
    }.getOrDefault(false)
}
