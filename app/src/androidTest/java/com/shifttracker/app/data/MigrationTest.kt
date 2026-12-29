package com.shifttracker.app.data

import android.content.Context
import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.Shift
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** An update of the app must never lose what was recorded before. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val file = context.getDatabasePath("migration-test.db")

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = InstrumentationRegistry.getInstrumentation(),
        file = file,
        driver = AndroidSQLiteDriver(),
        databaseClass = AppDatabase::class,
    )

    @Test
    fun version_1_keeps_its_shifts_workplaces_and_schedules() = runBlocking {
        file.delete()
        helper.createDatabase(1).apply {
            execSQL("INSERT INTO workplaces VALUES (1, 'Office', 52.52, 13.4, 150, 1)")
            execSQL("INSERT INTO schedules VALUES (1, 1, 31, 540, 1020, 60, NULL)")
            execSQL(
                "INSERT INTO shifts (id, workplaceId, workplaceName, zone, startAt, startSource, " +
                    "startNeedsReview, endAt, endSource, endNeedsReview, activeSlot, " +
                    "longShiftReminderSent, notes) VALUES (1, 1, 'Office', 'Europe/Berlin', 1000, " +
                    "'AUTOMATIC', 1, 3601000, 'MANUAL', 0, NULL, 0, 'note')",
            )
            execSQL(
                "INSERT INTO shifts (id, workplaceId, workplaceName, zone, startAt, startSource, " +
                    "startNeedsReview, activeSlot, longShiftReminderSent, notes) " +
                    "VALUES (2, 1, 'Office', 'Europe/Berlin', 9000000, 'MANUAL', 0, 1, 0, '')",
            )
            close()
        }
        helper.runMigrationsAndValidate(2).apply {
            execSQL("INSERT INTO waiting_arrivals VALUES (1, 5000, 6000, 'NO_SCHEDULE', 0)")
            close()
        }
        helper.runMigrationsAndValidate(3).close()
        helper.runMigrationsAndValidate(4).close()
        helper.runMigrationsAndValidate(5).close()
        helper.runMigrationsAndValidate(6).close()

        val database = androidx.room3.Room
            .databaseBuilder<AppDatabase>(context, file.absolutePath)
            .setDriver(AndroidSQLiteDriver())
            .build()
        try {
            val (running, finished) = database.shifts().all()
            assertThat(running.activeSlot).isEqualTo(Shift.ACTIVE)
            assertThat(finished.end?.at).isEqualTo(Instant.ofEpochMilli(3_601_000))
            assertThat(finished.start.needsReview).isTrue()
            assertThat(finished.notes).isEqualTo("note")
            assertThat(finished.hourlyRate).isNull()
            assertThat(finished.payRules).isNull()
            assertThat(database.daysOff().all()).isEmpty()
            assertThat(finished.breakMinutes).isEqualTo(0)
            assertThat(finished.extraPercent ?: finished.extraAmount).isNull()
            assertThat(database.workplaces().all().single().name).isEqualTo("Office")
            val schedule = database.schedules().all().single()
            assertThat(schedule.firstDate ?: schedule.lastDate).isNull()
            assertThat(schedule.skippedDates).isEmpty()
            assertThat(database.plannedShifts().all()).isEmpty()
            assertThat(database.tracking().arrivals().single().askAt).isNull()
            assertThat(database.tracking().visits()).isEmpty()
        } finally {
            database.close()
            file.delete()
        }
    }
}
