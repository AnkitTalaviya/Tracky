package com.shifttracker.app.ui.history

import com.shifttracker.app.ui.schedule.paidText
import com.shifttracker.app.export.dayOffLabel
import com.shifttracker.app.model.DayOff
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shifttracker.app.R
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.domain.ReviewReason
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.domain.WeekSection
import com.shifttracker.app.model.Shift
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.MaxContentWidth
import com.shifttracker.app.ui.common.cardContainer
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** The week and what was worked and earned in it. Its shifts follow on the same card. */
@Composable
fun WeekRow(week: WeekSection, rates: PayRates, now: Instant) {
    val formats = LocalFormats.current
    val title = if (LocalDate.now() in week.firstDay..week.lastDay) {
        stringResource(R.string.this_week)
    } else {
        formats.dateRange(week.firstDay, week.lastDay)
    }
    val pay = rates.total(week.days.flatMap { it.shifts }, week.days.mapNotNull { it.dayOff }, now)
    val spokenHours = formats.spokenDuration(week.total)
    Surface(
        Modifier
            .padding(top = 12.dp)
            .widthIn(max = MaxContentWidth)
            .fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            Modifier
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) { heading() },
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(
                formats.duration(week.total),
                Modifier.semantics { contentDescription = spokenHours },
                style = MaterialTheme.typography.titleSmall,
            )
            pay?.let {
                Text(formats.money(it, rates.currency), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** One shift: when, where, how long, and what it paid. */
@Composable
fun ShiftRow(
    shift: Shift,
    rates: PayRates,
    reasons: Set<ReviewReason>,
    now: Instant,
    isLast: Boolean,
    showsNotes: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick,
        Modifier
            .widthIn(max = MaxContentWidth)
            .fillMaxWidth(),
        shape = if (isLast) RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
        else RectangleShape,
        color = scheme.cardContainer,
    ) {
        Column {
            Row(
                Modifier
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                Arrangement.spacedBy(12.dp),
            ) {
                DayLabel(ShiftHistory.dayOf(shift))
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(
                        shift.workplaceName ?: stringResource(R.string.no_workplace),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(timesOf(shift), style = MaterialTheme.typography.bodyMedium)
                    Extras(shift, rates, now)
                    if (showsNotes && shift.notes.isNotBlank()) {
                        Text(
                            shift.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    reasons.forEach { ReasonLine(it) }
                }
                Figures(shift, rates, now)
            }
            if (!isLast) HorizontalDivider(color = scheme.surfaceContainerHighest)
        }
    }
}

/** A day off among the shifts. What it pays stands where a shift shows its pay. */
@Composable
fun DayOffRow(day: DayOff, rates: PayRates, isLast: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val formats = LocalFormats.current
    Surface(
        onClick,
        Modifier
            .widthIn(max = MaxContentWidth)
            .fillMaxWidth(),
        shape = if (isLast) RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
        else RectangleShape,
        color = scheme.cardContainer,
    ) {
        Column {
            Row(
                Modifier
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                Arrangement.spacedBy(12.dp),
            ) {
                DayLabel(day.date)
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(dayOffLabel(day.kind)),
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.tertiary,
                    )
                    Text(paidText(day), style = MaterialTheme.typography.bodyMedium)
                    day.workplaceName?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                rates.payOf(day)?.takeIf { it > 0 }?.let {
                    Text(formats.money(it, rates.currency), style = MaterialTheme.typography.titleMedium)
                }
            }
            if (!isLast) HorizontalDivider(color = scheme.surfaceContainerHighest)
        }
    }
}

@Composable
private fun DayLabel(date: LocalDate) {
    val formats = LocalFormats.current
    val spoken = formats.relativeDay(date)
    val width = with(LocalDensity.current) {
        MaterialTheme.typography.bodyMedium.fontSize.toDp()
    } * 3.4f
    Column(
        Modifier
            .width(width)
            .clearAndSetSemantics { contentDescription = spoken },
    ) {
        Text(
            formats.weekday(date.dayOfWeek),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            formats.dayAndMonth(date),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "09:00 – 17:00" */
@Composable
internal fun timesOf(shift: Shift): String {
    val formats = LocalFormats.current
    val end = shift.end?.let { formats.time(it.at, shift.zone) }
        ?: stringResource(if (shift.isActive) R.string.running_short else R.string.unknown_short)
    return stringResource(R.string.time_range, formats.time(shift.start.at, shift.zone), end)
}

/** Only what is out of the ordinary, so that most rows stay short. */
@Composable
internal fun Extras(shift: Shift, rates: PayRates, now: Instant) {
    val formats = LocalFormats.current
    if (shift.breakMinutes > 0) {
        Text(
            stringResource(
                R.string.break_of,
                formats.duration(Duration.ofMinutes(shift.breakMinutes.toLong())),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    rates.extraOf(shift, now)?.let {
        Text(
            stringResource(R.string.extra_of, formats.money(it, rates.currency)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun ReasonLine(reason: ReviewReason) {
    Row(Modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(
            painterResource(R.drawable.ic_warning),
            contentDescription = null,
            Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.tertiary,
        )
        Text(reviewText(reason), style = MaterialTheme.typography.bodySmall)
    }
}

/** The pay, or the hours if no pay is known, with the hours below it. */
@Composable
private fun Figures(shift: Shift, rates: PayRates, now: Instant) {
    val formats = LocalFormats.current
    val duration = shift.duration(now)
    val pay = rates.payOf(shift, now)
    val hours = duration?.let(formats::duration) ?: "–"
    val spokenHours = duration?.let(formats::spokenDuration) ?: stringResource(R.string.end_unknown)
    Column(horizontalAlignment = Alignment.End) {
        pay?.let {
            Text(formats.money(it, rates.currency), style = MaterialTheme.typography.titleMedium)
        }
        Text(
            hours,
            Modifier.semantics { contentDescription = spokenHours },
            style = if (pay == null) MaterialTheme.typography.titleMedium
            else MaterialTheme.typography.bodyMedium,
            color = if (pay == null) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
