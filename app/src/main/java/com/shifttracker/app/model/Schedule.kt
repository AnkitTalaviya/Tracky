package com.shifttracker.app.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

/**
 * A shift that repeats every week.
 *
 * Times are local wall-clock times with no zone attached. They become instants only when a concrete
 * date is known, which is how "09:00" stays 09:00 across daylight-saving changes.
 */
@Entity(
    tableName = "schedules",
    foreignKeys = [
        ForeignKey(
            entity = Workplace::class,
            parentColumns = ["id"],
            childColumns = ["workplaceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("workplaceId")],
)
data class Schedule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workplaceId: Long,
    /** The days on which the shift starts. */
    val days: Set<DayOfWeek>,
    val startTime: LocalTime,
    /** An end at or before [startTime] belongs to the following day. */
    val endTime: LocalTime,
    /**
     * How long before the start an arrival may already start the shift. The editor always uses the
     * defaults for this and [windowAfterMinutes]; other values come from older versions.
     */
    val windowBeforeMinutes: Int = DEFAULT_WINDOW_BEFORE_MINUTES,
    /** How long after the start an arrival still starts the shift. Null means until the shift ends. */
    val windowAfterMinutes: Int? = null,
    /** The first and last day a shift may start on. Null means no limit. */
    val firstDate: LocalDate? = null,
    val lastDate: LocalDate? = null,
    /** Single days taken out of the series, because the user is off or works other hours. */
    @ColumnInfo(defaultValue = "") val skippedDates: Set<LocalDate> = emptySet(),
) {
    fun startsOn(date: LocalDate): Boolean = date.dayOfWeek in days && date !in skippedDates &&
        (firstDate == null || date >= firstDate) && (lastDate == null || date <= lastDate)

    val endsNextDay: Boolean
        get() = endTime <= startTime

    /** Length by the clock face. The real length differs when daylight saving changes mid-shift. */
    val nominalDuration: Duration
        get() {
            val sameDay = Duration.between(startTime, endTime)
            return if (endsNextDay) sameDay.plusDays(1) else sameDay
        }

    companion object {
        const val DEFAULT_WINDOW_BEFORE_MINUTES = 60
    }
}
