package com.shifttracker.app.model

import androidx.room3.ColumnInfo
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.shifttracker.app.domain.PayRules
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Where a saved clock time came from. */
enum class TimeSource {
    /** Taken from a geofence event, so it is an estimate based on the phone's location. */
    AUTOMATIC,

    /** Tapped or typed by the user. */
    MANUAL,
}

/**
 * The start or the end of a shift.
 *
 * [at] is the saved time: shown, totalled, exported and editable. When the time began as a geofence
 * event, the evidence stays in [detectedAt] and [receivedAt] even after [at] is corrected by hand.
 */
data class ShiftTime(
    @ColumnInfo(name = "At") val at: Instant,
    @ColumnInfo(name = "Source") val source: TimeSource,
    /** When the phone's location first showed the crossing. */
    @ColumnInfo(name = "DetectedAt") val detectedAt: Instant? = null,
    /** When Android delivered the event to the app, which can be minutes later. */
    @ColumnInfo(name = "ReceivedAt") val receivedAt: Instant? = null,
    /** The app has a reason to doubt this time and asks the user to check it. */
    @ColumnInfo(name = "NeedsReview") val needsReview: Boolean = false,
) {
    /** The same clock time corrected by the user. The original event times are kept. */
    fun editedTo(newTime: Instant): ShiftTime =
        if (newTime == at) copy(needsReview = false)
        else copy(at = newTime, source = TimeSource.MANUAL, needsReview = false)

    companion object {
        fun manual(at: Instant) = ShiftTime(at, TimeSource.MANUAL)
    }
}

/**
 * One recorded shift.
 *
 * It is in exactly one of three states: running ([activeSlot] is set), finished with a known [end],
 * or finished with no end time because nobody could say when it ended.
 */
@Entity(
    tableName = "shifts",
    foreignKeys = [
        ForeignKey(
            entity = Workplace::class,
            parentColumns = ["id"],
            childColumns = ["workplaceId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index("workplaceId"),
        Index("startAt"),
        Index("activeSlot", unique = true),
    ],
)
data class Shift(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workplaceId: Long?,
    /** Copied from the workplace, so history still reads correctly after the workplace is deleted. */
    val workplaceName: String?,
    /** The time zone the shift was recorded in. Its times are always shown in this zone. */
    val zone: ZoneId,
    @Embedded(prefix = "start") val start: ShiftTime,
    @Embedded(prefix = "end") val end: ShiftTime?,
    /**
     * [ACTIVE] while the shift is running, otherwise null. SQLite lets a unique index hold any
     * number of nulls but only one [ACTIVE], so the database itself rules out two running shifts.
     */
    val activeSlot: Int?,
    /** When the matching schedule said this shift would end, if there was one. */
    val scheduledEnd: Instant? = null,
    /**
     * Set when the grace period ended this shift without asking. A return that happened before this
     * moment, but was reported late, reopens the shift.
     */
    val returnDeadline: Instant? = null,
    /** The "still working?" reminder is sent once per shift. */
    val longShiftReminderSent: Boolean = false,
    val notes: String = "",
    /**
     * Pay per hour for this shift alone, in [com.shifttracker.app.domain.Money] units. Null follows
     * the current rate. When a rate changes, earlier shifts get the old one written here.
     */
    val hourlyRate: Long? = null,
    /** Taken off the time worked. */
    @ColumnInfo(defaultValue = "0") val breakMinutes: Int = 0,
    /** Extra pay on top of the hourly pay, in thousandths of a percent. Never set with [extraAmount]. */
    val extraPercent: Long? = null,
    /** Extra pay as a fixed sum, in [com.shifttracker.app.domain.Money] units. */
    val extraAmount: Long? = null,
    /** Set when the rules for automatic extra pay changed after this shift. Null follows today's. */
    val payRules: PayRules? = null,
) {
    val isActive: Boolean
        get() = activeSlot != null

    val isEndMissing: Boolean
        get() = !isActive && end == null

    /** From this moment on, a shift that is still running looks forgotten. */
    val overdueAt: Instant
        get() = (scheduledEnd ?: start.at.plus(TYPICAL_LONGEST_SHIFT)).plus(OVERDUE_MARGIN)

    /**
     * Time worked: real elapsed time, so a night with a clock change is counted correctly, without
     * the unpaid break. Null if unknown.
     *
     * A finished shift counts whole minutes, because that is how its times are shown: 08:57 to 17:02
     * is always 8 h 5 min, and totals always match the rows above them.
     */
    fun duration(now: Instant): Duration? {
        val endedAt = end?.at
        val elapsed = when {
            endedAt != null -> Duration.between(
                start.at.truncatedTo(ChronoUnit.MINUTES),
                endedAt.truncatedTo(ChronoUnit.MINUTES),
            )

            isActive -> Duration.between(start.at, now)
            else -> return null
        }
        return elapsed.minusMinutes(breakMinutes.toLong()).coerceAtLeast(Duration.ZERO)
    }

    companion object {
        const val ACTIVE = 1
        private val TYPICAL_LONGEST_SHIFT: Duration = Duration.ofHours(12)
        private val OVERDUE_MARGIN: Duration = Duration.ofHours(4)
    }
}

enum class ChangeKind { CREATED, START, END, WORKPLACE, NOTES, REOPENED, CONFIRMED, RATE, BREAK, EXTRA }

/** One line of a shift's edit history. Times are stored as ISO-8601 instants. */
@Entity(
    tableName = "shift_changes",
    foreignKeys = [
        ForeignKey(
            entity = Shift::class,
            parentColumns = ["id"],
            childColumns = ["shiftId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("shiftId")],
)
data class ShiftChange(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val shiftId: Long,
    val changedAt: Instant,
    val kind: ChangeKind,
    val oldValue: String? = null,
    val newValue: String? = null,
)
