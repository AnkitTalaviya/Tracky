package com.shifttracker.app.domain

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
    /** Only for this shift. Null follows the usual rate. */
    val hourlyRate: Long? = null,
) {
    fun problem(now: Instant): EditProblem? = when {
        start > now -> EditProblem.START_IN_FUTURE
        end is EndChoice.At && end.time <= start -> EditProblem.END_BEFORE_START
        end is EndChoice.At && end.time > now -> EditProblem.END_IN_FUTURE
        else -> null
    }
}

enum class EditProblem { START_IN_FUTURE, END_BEFORE_START, END_IN_FUTURE }
