package com.shifttracker.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shifttracker.app.R
import com.shifttracker.app.ui.common.DateField
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.TimeField
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** What the user wants to set a time of their own for. */
enum class CustomQuestion { START, END, VISIT }

/** One time to pick, with quick choices such as the exact time that was detected. */
class TimeChoice(val initial: Instant, val suggestions: List<Instant>)

/**
 * Asks for the start, the end, or both.
 *
 * @param start null when the shift is already running. [runningSince] is then its start.
 * @param end null when the shift goes on.
 */
@Composable
fun CustomTimesDialog(
    title: String,
    start: TimeChoice?,
    end: TimeChoice?,
    runningSince: Instant?,
    zone: ZoneId,
    now: Instant,
    confirmLabel: String,
    onConfirm: (start: Instant?, end: Instant?) -> Unit,
    onDismiss: () -> Unit,
) {
    var startMillis by rememberSaveable { mutableLongStateOf(start?.initial?.toEpochMilli() ?: 0) }
    var endMillis by rememberSaveable { mutableLongStateOf(end?.initial?.toEpochMilli() ?: 0) }
    val chosenStart = if (start != null) Instant.ofEpochMilli(startMillis) else null
    val chosenEnd = if (end != null) Instant.ofEpochMilli(endMillis) else null
    val from = chosenStart ?: runningSince

    val problem = when {
        chosenStart != null && chosenStart > now -> R.string.problem_start_future
        chosenEnd != null && from != null && chosenEnd <= from -> R.string.problem_end_before_start
        chosenEnd != null && chosenEnd > now -> R.string.problem_end_future
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                Arrangement.spacedBy(12.dp),
            ) {
                if (start != null && chosenStart != null) {
                    MomentPicker(stringResource(R.string.start), start, chosenStart, zone) {
                        startMillis = it.toEpochMilli()
                    }
                }
                if (end != null && chosenEnd != null) {
                    MomentPicker(stringResource(R.string.end), end, chosenEnd, zone) {
                        endMillis = it.toEpochMilli()
                    }
                }
                if (problem != null) {
                    Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
                } else if (chosenEnd != null && from != null) {
                    val length = Duration.between(
                        from.truncatedTo(ChronoUnit.MINUTES),
                        chosenEnd.truncatedTo(ChronoUnit.MINUTES),
                    )
                    Text(stringResource(R.string.duration_is, LocalFormats.current.duration(length)))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = problem == null,
                onClick = { onDismiss(); onConfirm(chosenStart, chosenEnd) },
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun MomentPicker(
    label: String,
    choice: TimeChoice,
    value: Instant,
    zone: ZoneId,
    onChange: (Instant) -> Unit,
) {
    val formats = LocalFormats.current
    val local = value.atZone(zone)
    val shownTime = local.toLocalTime().truncatedTo(ChronoUnit.MINUTES)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DateField(
                stringResource(R.string.date_of, label),
                local.toLocalDate(),
                { onChange(it.atTime(local.toLocalTime()).atZone(zone).toInstant()) },
                Modifier.weight(1f),
            )
            TimeField(
                stringResource(R.string.time_of, label),
                shownTime,
                {
                    if (it != shownTime) {
                        onChange(local.toLocalDate().atTime(it).atZone(zone).toInstant())
                    }
                },
                Modifier.weight(1f),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choice.suggestions.distinctBy { it.truncatedTo(ChronoUnit.MINUTES) }.forEach { time ->
                FilterChip(
                    selected = time == value,
                    onClick = { onChange(time) },
                    label = { Text(formats.moment(time, zone)) },
                )
            }
        }
    }
}
