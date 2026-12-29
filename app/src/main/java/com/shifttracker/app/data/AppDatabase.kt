package com.shifttracker.app.data

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.PendingEnd
import com.shifttracker.app.model.PlannedShift
import com.shifttracker.app.model.Schedule
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
import com.shifttracker.app.model.TrackingLogEntry
import com.shifttracker.app.model.UnansweredVisit
import com.shifttracker.app.model.WaitingArrival
import com.shifttracker.app.model.Workplace
import com.shifttracker.app.model.WorkplaceMonitoring
import com.shifttracker.app.model.without

/**
 * Everything the app records. It lives in private app storage and is never backed up or uploaded.
 *
 * When a table changes, raise [version] and add a migration. There is no destructive fallback on
 * purpose: a missing migration has to fail loudly in development, never erase someone's shifts.
 */
@Database(
    entities = [
        Workplace::class,
        Schedule::class,
        Shift::class,
        ShiftChange::class,
        WorkplaceMonitoring::class,
        PendingEnd::class,
        WaitingArrival::class,
        UnansweredVisit::class,
        TrackingLogEntry::class,
        PlannedShift::class,
        DayOff::class,
    ],
    version = 6,
    // 2: hourly rates and planned shifts. Only new columns and a new table.
    // 3: arrivals wait for a minimum stay, and visits nobody answered for. The same.
    // 4: unpaid breaks and extra pay. Only new columns.
    // 5: weekly shifts can begin, end and leave out single days. Only new columns.
    // 6: days off, and rules for automatic extra pay. A new table and a new column.
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
    ],
    exportSchema = true,
)
@ColumnTypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun workplaces(): WorkplaceDao

    abstract fun schedules(): ScheduleDao

    abstract fun shifts(): ShiftDao

    abstract fun tracking(): TrackingDao

    abstract fun plannedShifts(): PlannedShiftDao

    abstract fun daysOff(): DayOffDao

    /** The weekly shifts, without the days that are taken off. */
    suspend fun weeklyShifts(): List<Schedule> = schedules().all().without(daysOff().all())

    companion object {
        const val FILE_NAME = "shift-tracker.db"

        fun open(context: Context): AppDatabase =
            Room.databaseBuilder<AppDatabase>(context.applicationContext, FILE_NAME)
                .setDriver(AndroidSQLiteDriver())
                .build()
    }
}
