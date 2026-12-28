package com.shifttracker.app.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shifttracker.app.R
import com.shifttracker.app.domain.PayRates
import com.shifttracker.app.domain.ReviewReason
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.domain.WeekSection
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.MaxContentWidth
import com.shifttracker.app.ui.common.SourceMarker
import com.shifttracker.app.ui.common.cardContainer
import com.shifttracker.app.ui.theme.figures
import java.time.Instant
import java.time.LocalDate

/** How the columns are laid out. The header and all rows share it, so that they line up. */
class TableStyle(
    val rates: PayRates,
    val showsPay: Boolean,
    /** Too narrow for five columns: the end goes below the start, and the pay below the hours. */
    val isStacked: Boolean,
    val dayWidth: Dp,
)

@Composable
fun rememberTableStyle(rates: PayRates, shifts: List<Shift>): TableStyle {
    val density = LocalDensity.current
    val showsPay = shifts.any { rates.rateOf(it) != null }
    // Large text needs as much room as a narrower screen has.
    val width = with(density) { LocalWindowInfo.current.containerSize.width.toDp() } /
        density.fontScale
    val formats = LocalFormats.current
    val needed = 300.dp + (if (showsPay) 70.dp else 0.dp) +
        (if (formats.usesTwentyFourHours()) 0.dp else 30.dp)
    return TableStyle(
        rates = rates,
        showsPay = showsPay,
        isStacked = width < needed,
        dayWidth = with(density) { MaterialTheme.typography.bodyMedium.fontSize.toDp() } * 3.4f,
    )
}

private val cellText: TextStyle
    @Composable get() = MaterialTheme.typography.figures.copy(fontSize = 16.sp, lineHeight = 22.sp)

@Composable
fun TableHeader(table: TableStyle) {
    val style = MaterialTheme.typography.labelMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val pay = stringResource(R.string.report_with_unit, stringResource(R.string.pay),
        table.rates.currency.currencyCode)
    Surface(
        Modifier
            .widthIn(max = MaxContentWidth)
            .fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier
                .padding(horizontal = 12.dp, vertical = 10.dp)
                // Every row says what its figures mean, so reading this out would only repeat it.
                .clearAndSetSemantics {},
            Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.report_day), Modifier.width(table.dayWidth), color, style = style)
            Cells(
                table,
                start = { Text(stringResource(R.string.start), color = color, style = style) },
                end = { Text(stringResource(R.string.end), color = color, style = style) },
                hours = { Text(stringResource(R.string.report_hours), color = color, style = style) },
                pay = { Text(pay, color = color, style = style, textAlign = TextAlign.End) },
            )
        }
    }
}

@Composable
private fun RowScope.Cells(
    table: TableStyle,
    start: @Composable () -> Unit,
    end: @Composable () -> Unit,
    hours: @Composable () -> Unit,
    pay: @Composable () -> Unit,
) {
    if (table.isStacked) {
        Column(Modifier.weight(1f)) {
            start()
            end()
        }
        Column(horizontalAlignment = Alignment.End) {
            hours()
            if (table.showsPay) pay()
        }
        return
    }
    Row(Modifier.weight(1f)) { start() }
    Row(Modifier.weight(1f)) { end() }
    Row(Modifier.weight(0.7f), Arrangement.End) { hours() }
    if (table.showsPay) Row(Modifier.weight(1.1f), Arrangement.End) { pay() }
}

@Composable
fun WeekRow(week: WeekSection, table: TableStyle, now: Instant) {
    val formats = LocalFormats.current
    val today = LocalDate.now()
    val title = if (today in week.firstDay..week.lastDay) {
        stringResource(R.string.this_week)
    } else {
        formats.dateRange(week.firstDay, week.lastDay)
    }
    val pay = table.rates.total(week.days.flatMap { it.shifts }, now)
    val spokenHours = formats.spokenDuration(week.total)
    Surface(
        Modifier
            .widthIn(max = MaxContentWidth)
            .fillMaxWidth(),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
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
                Text(
                    formats.money(it, table.rates.currency),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }
}

@Composable
fun ShiftTableRow(
    shift: Shift,
    table: TableStyle,
    reasons: Set<ReviewReason>,
    now: Instant,
    isLast: Boolean,
    onClick: () -> Unit,
) {
    val formats = LocalFormats.current
    val scheme = MaterialTheme.colorScheme
    val date = ShiftHistory.dayOf(shift)
    val duration = shift.duration(now)
    val pay = table.rates.payOf(shift, now)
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
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                Arrangement.spacedBy(8.dp),
            ) {
                val spokenDay = formats.relativeDay(date)
                Column(
                    Modifier
                        .width(table.dayWidth)
                        .clearAndSetSemantics { contentDescription = spokenDay },
                ) {
                    Text(
                        formats.weekday(date.dayOfWeek),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        formats.dayAndMonth(date),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Row(Modifier, Arrangement.spacedBy(8.dp)) {
                        Cells(
                            table,
                            start = { TimeWithMarker(shift.start, shift) },
                            end = {
                                shift.end?.let { TimeWithMarker(it, shift) } ?: Text(
                                    stringResource(
                                        if (shift.isActive) R.string.running_short
                                        else R.string.unknown_short,
                                    ),
                                    style = cellText,
                                )
                            },
                            hours = {
                                val spoken = duration?.let(formats::spokenDuration)
                                    ?: stringResource(R.string.end_unknown)
                                Text(
                                    duration?.let(formats::clockDuration) ?: "–",
                                    Modifier.semantics { contentDescription = spoken },
                                    style = cellText,
                                )
                            },
                            pay = {
                                val spoken = pay?.let { formats.money(it, table.rates.currency) }
                                Text(
                                    pay?.let { formats.amount(it, table.rates.currency) } ?: "–",
                                    Modifier.semantics { spoken?.let { contentDescription = it } },
                                    style = cellText,
                                )
                            },
                        )
                    }
                    Text(
                        shift.workplaceName ?: stringResource(R.string.no_workplace),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    reasons.forEach { reason ->
                        Row(Modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            Icon(
                                painterResource(R.drawable.ic_warning),
                                contentDescription = null,
                                Modifier.size(16.dp),
                                tint = scheme.tertiary,
                            )
                            Text(reviewText(reason), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (!isLast) HorizontalDivider(color = scheme.surfaceContainerHighest)
        }
    }
}

@Composable
private fun TimeWithMarker(time: ShiftTime, shift: Shift) {
    val spoken = stringResource(
        when (time.source) {
            TimeSource.AUTOMATIC -> R.string.source_automatic
            TimeSource.MANUAL -> R.string.source_manual
        },
    )
    Row(Modifier, Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
        Text(LocalFormats.current.time(time.at, shift.zone), style = cellText, maxLines = 1)
        SourceMarker(time.source, Modifier.semantics { contentDescription = spoken })
    }
}
