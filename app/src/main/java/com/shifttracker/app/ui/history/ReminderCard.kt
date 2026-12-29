package com.shifttracker.app.ui.history

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shifttracker.app.R
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.ReminderKind
import com.shifttracker.app.plans.PlanFile
import com.shifttracker.app.plans.canRemindOnTime
import com.shifttracker.app.ui.common.CardAction
import com.shifttracker.app.ui.common.DropdownField
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.NoticeCard
import com.shifttracker.app.ui.common.NoticeTone
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.openSafely
import com.shifttracker.app.ui.common.rememberPermissionRequest
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

private const val CUSTOM = -1
private const val MINUTES_PER_HOUR = 60
private val LEAD_TIMES = listOf(0, 5, 10, 15, 30, 45, 60, 90, 120, 180, 360, 720, 1440)

/** Whether, when and how the user is reminded of a planned shift. */
@Composable
fun ReminderCard(
    minutes: Int?,
    kind: ReminderKind,
    /** Null if the reminder is for several shifts. */
    start: Instant?,
    zone: ZoneId,
    now: Instant,
    onMinutesChange: (Int?) -> Unit,
    onKindChange: (ReminderKind) -> Unit,
) {
    val formats = LocalFormats.current
    var askCustom by rememberSaveable { mutableStateOf(false) }
    val custom = stringResource(R.string.reminder_custom)

    PlainCard {
        Text(stringResource(R.string.reminder), style = MaterialTheme.typography.titleMedium)
        DropdownField(
            label = stringResource(R.string.reminder_when),
            options = listOf(null) + (LEAD_TIMES + listOfNotNull(minutes)).distinct().sorted() + CUSTOM,
            selected = minutes,
            text = { if (it == CUSTOM) custom else leadTimeText(it, formats) },
            onSelect = { if (it == CUSTOM) askCustom = true else onMinutesChange(it) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (minutes != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReminderKind.entries.forEach { option ->
                    FilterChip(
                        selected = option == kind,
                        onClick = { onKindChange(option) },
                        label = {
                            Text(
                                stringResource(
                                    when (option) {
                                        ReminderKind.NOTIFICATION -> R.string.reminder_notification
                                        ReminderKind.ALARM -> R.string.reminder_alarm
                                    },
                                ),
                            )
                        },
                    )
                }
            }
            val at = start?.minus(Duration.ofMinutes(minutes.toLong()))
            if (at != null) Text(
                if (at <= now) {
                    stringResource(R.string.reminder_passed)
                } else {
                    stringResource(R.string.reminder_at, formats.moment(at, zone, now))
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (at <= now) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
            )
            if (kind == ReminderKind.ALARM) {
                Text(
                    stringResource(R.string.reminder_alarm_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (minutes != null) ReminderObstacles()
    if (askCustom) {
        LeadTimeDialog(minutes ?: MINUTES_PER_HOUR, onMinutesChange) { askCustom = false }
    }
}

@Composable
fun leadTimeText(minutes: Int?, formats: Formats): String = when (minutes) {
    null -> stringResource(R.string.reminder_none)
    0 -> stringResource(R.string.reminder_at_start)
    else -> stringResource(
        R.string.reminder_before,
        formats.duration(Duration.ofMinutes(minutes.toLong())),
    )
}

/** What Android currently does not allow, and where to change it. */
@Composable
private fun ReminderObstacles() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.canNotify()) }
    var onTime by remember { mutableStateOf(context.canRemindOnTime()) }
    LifecycleResumeEffect(Unit) {
        allowed = context.canNotify()
        onTime = context.canRemindOnTime()
        onPauseOrDispose {}
    }
    // Before Android 13, notifications can only be switched on in the settings.
    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        rememberPermissionRequest(Manifest.permission.POST_NOTIFICATIONS)
    } else {
        null
    }
    if (!allowed) {
        NoticeCard(
            title = stringResource(R.string.reminder_needs_notifications),
            text = stringResource(R.string.reminder_needs_notifications_text),
            tone = NoticeTone.ATTENTION,
            icon = R.drawable.ic_notifications_off,
            primary = if (permission != null) {
                CardAction(
                    stringResource(
                        if (permission.opensSettings) R.string.open_settings else R.string.go_on,
                    ),
                    permission.launch,
                )
            } else {
                CardAction(stringResource(R.string.open_settings)) {
                    context.openSafely(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                }
            },
        )
    }
    if (!onTime && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        NoticeCard(
            title = stringResource(R.string.reminder_may_be_late),
            text = stringResource(R.string.reminder_may_be_late_text),
            tone = NoticeTone.ATTENTION,
            icon = R.drawable.ic_alarm,
            primary = CardAction(stringResource(R.string.open_settings)) {
                context.openSafely(exactAlarmSettings(context))
            },
        )
    }
}

private fun Context.canNotify() = NotificationManagerCompat.from(this).areNotificationsEnabled()

@RequiresApi(Build.VERSION_CODES.S)
private fun exactAlarmSettings(context: Context) = Intent(
    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
    Uri.fromParts("package", context.packageName, null),
)

@Composable
private fun LeadTimeDialog(minutes: Int, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    var hours by rememberSaveable { mutableStateOf((minutes / MINUTES_PER_HOUR).toString()) }
    var rest by rememberSaveable { mutableStateOf((minutes % MINUTES_PER_HOUR).toString()) }
    // An empty field counts as zero.
    val total = (hours.ifBlank { "0" }.toIntOrNull() ?: -1).coerceAtMost(100_000) * MINUTES_PER_HOUR +
        (rest.ifBlank { "0" }.toIntOrNull() ?: 0).coerceAtMost(100_000)
    val isValid = total in 0..PlanFile.LONGEST_REMINDER_MINUTES
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reminder_custom_title)) },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NumberField(stringResource(R.string.reminder_hours), hours, Modifier.weight(1f)) {
                    hours = it
                }
                NumberField(stringResource(R.string.reminder_minutes), rest, Modifier.weight(1f)) {
                    rest = it
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = isValid,
                onClick = {
                    onSelect(total)
                    onDismiss()
                },
            ) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    modifier: Modifier,
    onChange: (String) -> Unit,
) = OutlinedTextField(
    value = value,
    onValueChange = { text -> onChange(text.filter { it in '0'..'9' }.take(4)) },
    label = { Text(label) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    modifier = modifier,
)
