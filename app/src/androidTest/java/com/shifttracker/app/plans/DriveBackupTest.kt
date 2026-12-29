package com.shifttracker.app.plans

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.container
import com.shifttracker.app.domain.EndChoice
import com.shifttracker.app.domain.ShiftEdit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

/** Uses the app's real container and a file on the phone instead of Drive. Deletes the app's data. */
@RunWith(AndroidJUnit4::class)
class DriveBackupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val app = context.container
    private val file = File(context.cacheDir, "drive-test.json")
    private val start = Instant.parse("2026-12-07T08:00:00Z")

    @Before
    @After
    fun erase() = runBlocking {
        app.eraser.eraseEverything()
        file.delete()
        Unit
    }

    private suspend fun addShift(day: Long) = app.engine.addShift(
        ShiftEdit(null, start.plusSeconds(day * 86_400), EndChoice.At(start.plusSeconds(day * 86_400 + 3_600)), ""),
    )

    @Test
    fun saves_changes_and_can_be_restored_after_everything_was_deleted() = runBlocking<Unit> {
        app.settings.setDriveFile(Uri.fromFile(file).toString())
        // Nothing recorded yet, so nothing is written over what may be there.
        assertThat(app.driveBackup.save()).isTrue()
        assertThat(file.exists()).isFalse()

        addShift(0)
        assertThat(app.driveBackup.save()).isTrue()
        val first = file.readText()
        assertThat(app.driveBackup.save()).isTrue()
        assertThat(file.readText()).isEqualTo(first)

        addShift(1)
        assertThat(app.driveBackup.save()).isTrue()
        assertThat(app.settings.backup.first().savedAt).isNotNull()

        app.eraser.eraseEverything()
        assertThat(app.settings.driveFile.first()).isNull()
        app.driveBackup.save()
        val found = app.planTransfer.preview(Uri.fromFile(file))
        assertThat(found.newShifts).isEqualTo(2)
        app.planTransfer.import(found.contents)
        assertThat(app.database.shifts().all()).hasSize(2)
    }

    @Test
    fun a_failure_is_kept_until_the_next_success() = runBlocking<Unit> {
        addShift(0)
        app.settings.setDriveFile(Uri.fromFile(File(context.cacheDir, "missing/a.json")).toString())
        assertThat(app.driveBackup.save()).isFalse()
        assertThat(app.settings.driveFile.first()?.hasFailed).isTrue()
        app.settings.setDriveFile(Uri.fromFile(file).toString())
        assertThat(app.driveBackup.save()).isTrue()
        assertThat(app.settings.driveFile.first()?.hasFailed).isFalse()
    }

    @Test
    fun an_old_backup_is_not_replaced_before_it_was_restored() = runBlocking<Unit> {
        addShift(0)
        app.settings.setDriveFile(Uri.fromFile(file).toString())
        app.driveBackup.save()
        assertThat(app.driveBackup.holdsOtherShifts(Uri.fromFile(file))).isFalse()
        // The same file, seen from a new phone.
        app.eraser.eraseEverything()
        addShift(5)
        assertThat(app.driveBackup.holdsOtherShifts(Uri.fromFile(file))).isTrue()
        app.planTransfer.import(app.planTransfer.preview(Uri.fromFile(file)).contents)
        assertThat(app.driveBackup.holdsOtherShifts(Uri.fromFile(file))).isFalse()
        file.writeText("")
        assertThat(app.driveBackup.holdsOtherShifts(Uri.fromFile(file))).isFalse()
    }

    @Test
    fun only_google_drive_is_accepted() = runBlocking<Unit> {
        file.writeText("something else")
        assertThat(app.driveBackup.start(Uri.fromFile(file))).isEqualTo(DriveResult.NOT_DRIVE)
        assertThat(file.readText()).isEqualTo("something else")
        assertThat(app.settings.driveFile.first()).isNull()
    }
}
