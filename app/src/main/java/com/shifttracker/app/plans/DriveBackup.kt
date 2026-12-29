package com.shifttracker.app.plans

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.shifttracker.app.container
import com.shifttracker.app.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit

/** The file in Google Drive that is kept up to date. */
data class DriveFile(val uri: String, val hasFailed: Boolean)

enum class DriveResult {
    SAVED,
    NOT_DRIVE,

    /** The file is a backup of shifts that this phone does not have. It was left as it is. */
    HAS_OTHER_SHIFTS,
    FAILED,
}

/**
 * Keeps one backup file in the user's Google Drive up to date.
 *
 * The user creates the file once in Android's file picker. The Drive app on the phone does the
 * upload with the account it is signed in to, so this app needs no login and sees no other file.
 */
class DriveBackup(
    private val context: Context,
    private val settings: SettingsStore,
    private val transfer: PlanTransfer,
) {
    /** Turning it off waits for a running save, so nothing is written afterwards. */
    private val lock = Mutex()

    private val resolver get() = context.contentResolver

    suspend fun start(file: Uri): DriveResult {
        if (file.authority != DRIVE) {
            deleteIfEmpty(file)
            return DriveResult.NOT_DRIVE
        }
        try {
            resolver.takePersistableUriPermission(file, ACCESS)
        } catch (_: SecurityException) {
            return DriveResult.FAILED
        }
        if (holdsOtherShifts(file)) {
            resolver.releasePersistableUriPermission(file, ACCESS)
            return DriveResult.HAS_OTHER_SHIFTS
        }
        settings.setDriveFile(file.toString())
        if (save()) return DriveResult.SAVED
        stop()
        return DriveResult.FAILED
    }

    /** On a new phone, replacing the old backup before restoring it would lose everything in it. */
    internal suspend fun holdsOtherShifts(file: Uri): Boolean = try {
        transfer.preview(file).run { newShifts + newDaysOff > 0 }
    } catch (_: PlanFileException) {
        false
    } catch (_: IOException) {
        false
    }

    /** The file stays in Drive. */
    suspend fun stop() = lock.withLock {
        val file = settings.driveFile.first() ?: return@withLock
        WorkManager.getInstance(context).cancelUniqueWork(JOB)
        settings.setDriveFile(null)
        try {
            resolver.releasePersistableUriPermission(file.uri.toUri(), ACCESS)
        } catch (_: SecurityException) {
            // Already gone, for example because the Drive app was removed.
        }
    }

    /** Call after any change. Several changes in a row are saved together. */
    suspend fun saveSoon() {
        if (settings.driveFile.first() == null) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            JOB,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DriveBackupWorker>()
                .setInitialDelay(DELAY_SECONDS, TimeUnit.SECONDS)
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build(),
        )
    }

    /** False if the file could not be written. True also if there was nothing new to save. */
    suspend fun save(): Boolean = lock.withLock {
        while (true) {
            val file = settings.driveFile.first() ?: return@withLock true
            val now = Instant.now()
            val contents = transfer.contents(withShifts = true)
            // An app without any data must never replace a good backup.
            if (contents.workplaces.isEmpty() && contents.shifts.isNullOrEmpty() &&
                contents.daysOff.isEmpty()
            ) return@withLock true
            val fingerprint = fingerprint(contents)
            if (fingerprint == settings.driveFingerprint()) return@withLock true
            if (!write(file.uri.toUri(), PlanFile.write(contents, now))) {
                settings.setDriveFailed()
                return@withLock false
            }
            settings.setDriveSaved(fingerprint, now)
            // Once more, in case something changed while it was being written.
        }
        @Suppress("UNREACHABLE_CODE")
        false
    }

    private suspend fun write(file: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val stream = resolver.openOutputStream(file, "wt") ?: return@withContext false
            stream.use { it.write(text.toByteArray()) }
            true
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            // The Drive app reports a missing file or account in several ways.
            false
        }
    }

    /** Removes what the picker just created, but never a file that was there before. */
    private suspend fun deleteIfEmpty(file: Uri) = withContext(Dispatchers.IO) {
        try {
            val size = resolver.openFileDescriptor(file, "r")?.use { it.statSize }
            if (size == 0L) DocumentsContract.deleteDocument(resolver, file)
        } catch (_: IOException) {
            // An empty file is left behind.
        } catch (_: RuntimeException) {
            // As above.
        }
    }

    /** Leaves out the time of the backup, so that it changes only with the contents. */
    private fun fingerprint(contents: PlanContents): String =
        MessageDigest.getInstance("SHA-256")
            .digest(PlanFile.write(contents, Instant.EPOCH).toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val FILE_NAME = "shift-tracker-backup.json"
        private const val DRIVE = "com.google.android.apps.docs.storage"
        private const val JOB = "drive-backup"
        private const val DELAY_SECONDS = 15L
        private const val ACCESS =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

class DriveBackupWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result = when {
        applicationContext.container.driveBackup.save() -> Result.success()
        runAttemptCount < ATTEMPTS -> Result.retry()
        // The next change tries again.
        else -> Result.failure()
    }

    private companion object {
        const val ATTEMPTS = 5
    }
}
