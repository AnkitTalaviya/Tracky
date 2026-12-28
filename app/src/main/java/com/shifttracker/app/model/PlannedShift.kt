package com.shifttracker.app.model

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

enum class ReminderKind {
    /** An ordinary notification. */
    NOTIFICATION,

    /** Rings like an alarm clock until it is stopped. */
    ALARM,
}

/**
 * One shift on one date that has not been worked yet.
 *
 * It is a plan, never a record: it becomes a [Shift] only when the user clocks in, arrives, or
 * confirms afterwards that it took place. Like a [Schedule], it holds local wall-clock times.
 */
@Entity(
    tableName = "planned_shifts",
    foreignKeys = [
        ForeignKey(
            entity = Workplace::class,
            parentColumns = ["id"],
            childColumns = ["workplaceId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("workplaceId")],
)
data class PlannedShift(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workplaceId: Long?,
    /** The day the shift starts. */
    val date: LocalDate,
    val startTime: LocalTime,
    /** An end at or before [startTime] belongs to the following day. */
    val endTime: LocalTime,
    val notes: String = "",
    /** How long before the start to remind the user. Null means no reminder. */
    val reminderMinutes: Int? = null,
    val reminderKind: ReminderKind = ReminderKind.NOTIFICATION,
    /** Set once the reminder was shown or its time had passed, so that it never comes twice. */
    val reminderHandledAt: Instant? = null,
) {
    /** The same times as a schedule, so both follow the same calendar rules. */
    fun asSchedule() = Schedule(
        workplaceId = workplaceId ?: 0,
        days = setOf(date.dayOfWeek),
        startTime = startTime,
        endTime = endTime,
    )
}
