package com.shifttracker.app.domain

import java.time.Duration
import java.time.Instant

/** The end of a shift as chosen in the editor. */
sealed interface EndChoice {
    data class At(val time: Instant) : EndChoice

    data object StillRunning : EndChoice

    /** The user does not know. Saved as missing instead of guessed. */
    data object Unknown : EndChoice
}

/** What the user wants a shift to look like. */
data class ShiftEdit(
    val workplaceId: Long?,
    val start: Instant,
    val end: EndChoice,
    val notes: String,
    val breakMinutes: Int = 0,
    /** At most one of the two is set. See [com.shifttracker.app.model.Shift]. */
    val extraPercent: Long? = null,
    val extraAmount: Long? = null,
    /** Drops a rate kept from before a raise, so that the shift is paid at today's rate. */
    val useCurrentRate: Boolean = false,
) {
    fun problem(now: Instant): EditProblem? = when {
        start > now -> EditProblem.START_IN_FUTURE
        end is EndChoice.At && end.time <= start -> EditProblem.END_BEFORE_START
        end is EndChoice.At && end.time > now -> EditProblem.END_IN_FUTURE
        end is EndChoice.At && breakMinutes > 0 &&
            Duration.between(start, end.time).toMinutes() <= breakMinutes ->
            EditProblem.BREAK_TOO_LONG

        else -> null
    }
}

enum class EditProblem { START_IN_FUTURE, END_BEFORE_START, END_IN_FUTURE, BREAK_TOO_LONG }
