package com.shifttracker.app.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.shifttracker.app.R
import com.shifttracker.app.ui.common.DropdownField
import com.shifttracker.app.ui.common.LocalFormats
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

@Composable
fun WeekdayChips(days: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    val formats = LocalFormats.current
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            formats.weekdays.forEach { day ->
                val selected = day in days
                val name = formats.weekdayInFull(day)
                FilterChip(
                    selected = selected,
                    onClick = { onChange(if (selected) days - day else days + day) },
                    label = {
                        Text(
                            formats.weekday(day),
                            Modifier.semantics { contentDescription = name },
                        )
                    },
                )
            }
        }
        if (days.isEmpty()) {
            Text(
                stringResource(R.string.pick_a_day),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** The end of a month covers planning month by month. Null repeats for good. */
@Composable
fun RepeatUntilField(from: LocalDate, value: LocalDate?, onChange: (LocalDate?) -> Unit) {
    val formats = LocalFormats.current
    val noEnd = stringResource(R.string.repeat_no_end)
    val month = from.withDayOfMonth(1)
    val ends = (0L..2L).map { month.plusMonths(it).with(TemporalAdjusters.lastDayOfMonth()) }
    DropdownField(
        label = stringResource(R.string.repeat_until),
        options = listOf(null) + (ends + listOfNotNull(value)).distinct().sorted(),
        selected = value,
        text = { it?.let(formats::fullDate) ?: noEnd },
        onSelect = onChange,
        modifier = Modifier.fillMaxWidth(),
    )
}
