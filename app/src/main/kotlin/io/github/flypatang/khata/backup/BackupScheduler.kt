package io.github.flypatang.khata.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import io.github.flypatang.khata.data.Settings
import java.util.concurrent.TimeUnit

/** Keeps the periodic backup work in line with the settings. */
object BackupScheduler {
    const val WORK_NAME = "khata-backup"

    /** Enqueues the periodic backup when backups are on and a destination is set, otherwise cancels it. */
    fun apply(context: Context, settings: Settings) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        val hasDestination = settings.folderUri.isNotBlank() || settings.webDavUrl.isNotBlank()
        if (!settings.backupEnabled || !hasDestination) {
            workManager.cancelUniqueWork(WORK_NAME)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
        if (settings.webDavUrl.isNotBlank()) {
            constraints.setRequiredNetworkType(NetworkType.CONNECTED)
        }

        val request = PeriodicWorkRequestBuilder<BackupWorker>(
            settings.backupIntervalHours.coerceAtLeast(1).toLong(),
            TimeUnit.HOURS,
        )
            .setConstraints(constraints.build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}
