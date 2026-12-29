package com.shifttracker.app.export

import com.shifttracker.app.domain.ExtraReason
import android.content.res.Resources
import androidx.annotation.StringRes
import com.shifttracker.app.R
import com.shifttracker.app.domain.ReviewReason
import com.shifttracker.app.model.DayOffKind
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource

/** The words of the PDF and Excel reports, in the language of the phone. */
class ReportLabels(private val resources: Resources) {

    operator fun get(@StringRes id: Int): String = resources.getString(id)

    fun of(@StringRes id: Int, vararg arguments: Any): String = resources.getString(id, *arguments)

    /** "Pay (EUR)" */
    fun withUnit(@StringRes id: Int, unit: String): String =
        resources.getString(R.string.report_with_unit, resources.getString(id), unit)

    fun source(time: ShiftTime): String = get(
        when (time.source) {
            TimeSource.AUTOMATIC -> R.string.source_automatic
            TimeSource.MANUAL -> R.string.source_manual
        },
    )

    fun missingEnd(shift: Shift): String =
        get(if (shift.isActive) R.string.running_now else R.string.end_unknown)

    fun reason(reason: ReviewReason): String = get(reviewLabel(reason))
}

@StringRes
fun extraReasonLabel(reason: ExtraReason): Int = when (reason) {
    ExtraReason.NIGHT -> R.string.extra_night
    ExtraReason.SUNDAY -> R.string.extra_sunday
    ExtraReason.OVERTIME -> R.string.extra_overtime
}

@StringRes
fun dayOffLabel(kind: DayOffKind): Int = when (kind) {
    DayOffKind.VACATION -> R.string.off_vacation
    DayOffKind.SICK -> R.string.off_sick
    DayOffKind.HOLIDAY -> R.string.off_holiday
}

@StringRes
fun reviewLabel(reason: ReviewReason): Int = when (reason) {
    ReviewReason.START_UNCERTAIN -> R.string.review_start
    ReviewReason.END_UNCERTAIN -> R.string.review_end
    ReviewReason.END_MISSING -> R.string.review_missing
    ReviewReason.STILL_RUNNING -> R.string.review_running
    ReviewReason.OVERLAPS -> R.string.review_overlaps
    ReviewReason.VERY_LONG -> R.string.review_long
}
