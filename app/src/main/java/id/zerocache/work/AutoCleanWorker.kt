package id.zerocache.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import id.zerocache.data.CleanHistory
import id.zerocache.data.CleanRecord
import id.zerocache.data.JunkKind
import id.zerocache.data.StorageScanner
import java.util.concurrent.TimeUnit

/**
 * Bersih otomatis di latar belakang: hanya file sampah (tanpa Aksesibilitas, karena itu butuh layar menyala).
 * Isi tempat sampah tidak dikosongkan otomatis, supaya file yang baru kamu hapus masih bisa dipulihkan.
 */
class AutoCleanWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val scanner = StorageScanner(applicationContext)
        if (!scanner.hasAllFilesAccess()) return Result.success()
        val junk = scanner.scanJunk().filter { it.kind != JunkKind.TRASH }
        val (files, bytes) = scanner.deleteJunk(junk)
        if (files > 0) CleanHistory(applicationContext).add(CleanRecord(System.currentTimeMillis(), bytes, 0, files))
        return Result.success()
    }

    companion object {
        private const val NAME = "zerocache-auto-clean"

        /** days = 0 mematikan jadwal. */
        fun schedule(context: Context, days: Int) {
            val wm = WorkManager.getInstance(context)
            context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putInt("auto_days", days).apply()
            if (days <= 0) { wm.cancelUniqueWork(NAME); return }
            val req = PeriodicWorkRequestBuilder<AutoCleanWorker>(days.toLong(), TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresCharging(true).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun currentDays(context: Context) = context.getSharedPreferences("ui", Context.MODE_PRIVATE).getInt("auto_days", 0)
    }
}
