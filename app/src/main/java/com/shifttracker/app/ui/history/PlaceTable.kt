package com.shifttracker.app.ui.history

import com.shifttracker.app.ui.schedule.paidText
import com.shifttracker.app.export.dayOffLabel
import com.shifttracker.app.model.DayOff
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shifttracker.app.R
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.domain.ReviewReason
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.model.Shift
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.MaxContentWidth
import com.shifttracker.app.ui.common.PageMargin
import com.shifttracker.app.ui.common.cardContainer
import java.time.Instant

// The shifts of a single workplace. Its name stands above the table, so the rows leave it out.

/** The same three columns in the heading, the rows and the total. */
@Composable
private fun Columns(
    date: @Composable RowScope.() -> Unit,
    hours: String,
    pay: String?,
    style: TextStyle,
    modifier: Modifier = Modifier,
    spokenHours: String = hours,
) {
    Row(
        modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1.3f), verticalAlignment = Alignment.CenterVertically, content = date)
        Text(
            hours,
            Modifier
                .weight(1f)
                .semantics { contentDescription = spokenHours },
            style = style,
            textAlign = TextAlign.End,
        )
        if (pay != null) Text(pay, Modifier.weight(1f), style = style, textAlign = TextAlign.End)
    }
}

/** A tap on the date turns the order around. */
@Composable
fun PlaceTableHeader(showsPay: Boolean, newestFirst: Boolean, onSort: () -> Unit) {
    val order = stringResource(if (newestFirst) R.string.newest_first else R.string.oldest_first)
    val style = MaterialTheme.typography.titleSmall
    Surface(
        Modifier
            .widthIn(max = MaxContentWidth)
            .fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Columns(
            date = {
                Row(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clickable(onClick = onSort),
                    Arrangement.spacedBy(8.dp),
                    Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.report_date), style = style)
                    Icon(
                        painterResource(R.drawable.ic_arrow_back),
                        contentDescription = order,
                        Modifier
                            .size(18.dp)
                            .rotate(if (newestFirst) -90f else 90f),
                    )
                }
            },
            hours = stringResource(R.string.report_hours),
            pay = if (showsPay) stringResource(R.string.pay) else null,
            style = style,
        )
    }
}

@Composable
fun PlaceTableRow(
    shift: Shift,
    rates: PayRates,
    showsPay: Boolean,
    reasons: Set<ReviewReason>,
    now: Instant,
    isShaded: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
) {
    val formats = LocalFormats.current
    val scheme = MaterialTheme.colorScheme
    val duration = shift.duration(now)
    Surface(
        onClick,
        Modifier
            .widthIn(max = MaxContentWidth)
            .fillMaxWidth(),
        shape = if (isLast) RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
        else RectangleShape,
        color = if (isShaded) scheme.surfaceContainerHigh else scheme.cardContainer,
    ) {
        Columns(
            date = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        formats.day(ShiftHistory.dayOf(shift)),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(timesOf(shift), style = MaterialTheme.typography.bodyMedium)
                    Extras(shift, rates, now)
                    reasons.forEach { ReasonLine(it) }
                }
            },
            hours = duration?.let(formats::duration) ?: "–",
            spokenHours = duration?.let(formats::spokenDuration)
                ?: stringResource(R.string.end_unknown),
            pay = if (!showsPay) null
            else rates.payOf(shift, now)?.let { formats.money(it, rates.currency) } ?: "–",
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
fun PlaceTableOffRow(
    day: DayOff,
    rates: PayRates,
    showsPay: Boolean,
    isShaded: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
) {
    val formats = LocalFormats.current
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick,
        Modifier
            .widthIn(max = MaxContentWidth)
            .fillMaxWidth(),
        shape = if (isLast) RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
        else RectangleShape,
        color = if (isShaded) scheme.surfaceContainerHigh else scheme.cardContainer,
    ) {
        Columns(
            date = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(formats.day(day.date), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(dayOffLabel(day.kind)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.tertiary,
                    )
                    Text(
                        paidText(day),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            },
            // Nothing was worked, so the column adds up to the total below.
            hours = "–",
            spokenHours = paidText(day),
            pay = if (!showsPay) null
            else rates.payOf(day)?.let { formats.money(it, rates.currency) } ?: "–",
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/** Stays in place below the scrolling rows. */
@Composable
fun PlaceTableTotal(shifts: List<Shift>, daysOff: List<DayOff>, rates: PayRates, now: Instant) {
    val formats = LocalFormats.current
    val worked = ShiftHistory.total(shifts, now)
    val extra = rates.totalExtra(shifts, now)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.padding(horizontal = PageMargin),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Columns(
                date = {
                    Column {
                        Text(
                            stringResource(R.string.total),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            pluralStringResource(R.plurals.shift_count, shifts.size, shifts.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                        if (extra > 0) {
                            Text(
                                stringResource(R.string.extra_of, formats.money(extra, rates.currency)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (daysOff.isNotEmpty()) {
                            Text(
                                pluralStringResource(R.plurals.days_off_count, daysOff.size, daysOff.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                },
                hours = formats.duration(worked),
                spokenHours = formats.spokenDuration(worked),
                pay = rates.total(shifts, daysOff, now)?.let { formats.money(it, rates.currency) },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.widthIn(max = MaxContentWidth),
            )
        }
    }
}
