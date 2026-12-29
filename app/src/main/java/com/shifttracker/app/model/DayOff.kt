package com.shifttracker.app.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.Duration
import java.time.LocalDate

enum class DayOffKind { VACATION, SICK, HOLIDAY }

/**
 * A day without work that may be paid all the same.
 *
 * Weekly shifts do not take place on it. They are only hidden, so they are back once it is deleted.
 */
@Entity(
    tableName = "days_off",
    foreignKeys = [
        ForeignKey(
            entity = Workplace::class,
            parentColumns = ["id"],
            childColumns = ["workplaceId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("date", unique = true), Index("workplaceId")],
)
data class DayOff(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: LocalDate,
    val kind: DayOffKind,
    /** What is paid as if it had been worked. Zero if the day is unpaid. */
    val paidMinutes: Int,
    /** Whose hourly rate applies. */
    val workplaceId: Long?,
    /** Copied from the workplace, like the name in a [Shift]. */
    val workplaceName: String?,
    /** Set when the rate changed after this day. See [Shift.hourlyRate]. */
    val hourlyRate: Long? = null,
    /** The same for all days that were entered together, such as one vacation. */
    @ColumnInfo(defaultValue = "0") val batch: Long = 0,
) {
    val paid: Duration get() = Duration.ofMinutes(paidMinutes.toLong())
}

/** The weekly shifts that remain once [daysOff] are taken out. Only for reading, never to be saved. */
fun List<Schedule>.without(daysOff: List<DayOff>): List<Schedule> {
    if (daysOff.isEmpty()) return this
    val dates = daysOff.map { it.date }
    return map { it.copy(skippedDates = it.skippedDates + dates) }
}
