package com.shifttracker.app.tracking

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.shifttracker.app.container
import java.util.concurrent.TimeUnit

/** Checks that geofences are still in place and that nothing overdue was missed. */
class TrackingWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val container = applicationContext.container
        container.engine.processDue()
        val result = container.trackingSync.sync(SyncReason.HEALTH_CHECK)
        val isRetry = tags.contains(TAG_RETRY)
        return if (result == SyncResult.FAILED && isRetry) Result.retry() else Result.success()
    }

    companion object {
        const val TAG_RETRY = "retry"
    }
}

class WorkManagerJobs(private val context: Context) : TrackingJobs {

    private val workManager get() = WorkManager.getInstance(context)

    override fun keepHealthChecks() {
        workManager.enqueueUniquePeriodicWork(
            HEALTH_CHECK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<TrackingWorker>(HEALTH_CHECK_HOURS, TimeUnit.HOURS)
                .setInitialDelay(HEALTH_CHECK_HOURS, TimeUnit.HOURS)
                .build(),
        )
    }

    override fun startRecovery() {
        workManager.enqueueUniquePeriodicWork(
            RECOVERY,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<TrackingWorker>(RECOVERY_MINUTES, TimeUnit.MINUTES)
                .setInitialDelay(RECOVERY_MINUTES, TimeUnit.MINUTES)
                .build(),
        )
    }

    override fun retrySoon() {
        workManager.enqueueUniqueWork(
            RETRY,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<TrackingWorker>()
                .addTag(TrackingWorker.TAG_RETRY)
                .setInitialDelay(1, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build(),
        )
    }

    override fun stopRecovery() {
        workManager.cancelUniqueWork(RECOVERY)
        workManager.cancelUniqueWork(RETRY)
    }

    override fun cancelAll() {
        stopRecovery()
        workManager.cancelUniqueWork(HEALTH_CHECK)
    }

    private companion object {
        const val HEALTH_CHECK = "tracking-health-check"
        const val RECOVERY = "tracking-recovery"
        const val RETRY = "tracking-retry"
        const val HEALTH_CHECK_HOURS = 12L
        const val RECOVERY_MINUTES = 30L
    }
}
