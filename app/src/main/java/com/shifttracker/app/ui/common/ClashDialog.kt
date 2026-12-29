package com.shifttracker.app.ui.common

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.shifttracker.app.R
import com.shifttracker.app.domain.Occurrence
import com.shifttracker.app.model.Shift
import java.time.LocalDate
import java.time.LocalTime

/** The existing shift that is at the same time as the one being saved. */
data class Clash(
    val workplace: String?,
    val date: LocalDate,
    val start: LocalTime,
    /** Null while that shift is still running. */
    val end: LocalTime?,
) {
    constructor(shift: Occurrence, workplace: String?) :
        this(workplace, shift.date, shift.startTime, shift.endTime)

    constructor(shift: Shift) : this(
        shift.workplaceName,
        shift.start.at.atZone(shift.zone).toLocalDate(),
        shift.start.at.atZone(shift.zone).toLocalTime(),
        shift.end?.at?.atZone(shift.zone)?.toLocalTime(),
    )
}

/** Nobody can be at two places at once, so this is most likely a mistake. */
@Composable
fun ClashDialog(clash: Clash, onSaveAnyway: () -> Unit, onDismiss: () -> Unit) =
    ClashDialog(listOf(clash), onSaveAnyway, onDismiss)

private const val MOST_LISTED = 5

/** For several new shifts at once, of which some collide. */
@Composable
fun ClashDialog(clashes: List<Clash>, onSaveAnyway: () -> Unit, onDismiss: () -> Unit) {
    val single = clashes.singleOrNull()
    val shift = if (single != null) {
        clashText(single, "\n")
    } else {
        clashes.take(MOST_LISTED).map { clashText(it, " · ") }.joinToString("\n\n") +
            if (clashes.size > MOST_LISTED) "\n\n…" else ""
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(painterResource(R.drawable.ic_warning), null, tint = MaterialTheme.colorScheme.error)
        },
        title = { Text(stringResource(R.string.clash_title)) },
        text = {
            Text(stringResource(R.string.clash_text, shift), Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.clash_change)) } },
        dismissButton = { TextButton(onSaveAnyway) { Text(stringResource(R.string.save_anyway)) } },
    )
}

@Composable
private fun clashText(clash: Clash, separator: String): String {
    val formats = LocalFormats.current
    val hours = clash.end?.let { formats.timeRange(clash.start, it) }
        ?: stringResource(R.string.running_now)
    return listOf(
        clash.workplace ?: stringResource(R.string.no_workplace),
        formats.day(clash.date),
        hours,
    ).joinToString(separator)
}
