package io.github.flypatang.khata.backup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.flypatang.khata.KhataApp

/** Runs a scheduled backup. Failures are retried until the third attempt, then given up. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as KhataApp).container
        val report = container.backupManager.backupNow()
        return when {
            report.ok -> Result.success()
            report.retriable && runAttemptCount < MAX_ATTEMPTS -> Result.retry()
            else -> Result.failure()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}
