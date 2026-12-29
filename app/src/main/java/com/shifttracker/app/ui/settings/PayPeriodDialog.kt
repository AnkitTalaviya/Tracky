package com.shifttracker.app.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.shifttracker.app.R
import com.shifttracker.app.domain.PayPeriod
import com.shifttracker.app.domain.PayPeriodKind
import com.shifttracker.app.ui.common.DateField
import com.shifttracker.app.ui.common.LocalFormats
import java.time.LocalDate

@Composable
fun payPeriodText(kind: PayPeriodKind): String = stringResource(
    when (kind) {
        PayPeriodKind.CALENDAR_MONTH -> R.string.period_calendar_month
        PayPeriodKind.MONTH -> R.string.period_month
        PayPeriodKind.WEEK -> R.string.period_week
        PayPeriodKind.TWO_WEEKS -> R.string.period_two_weeks
        PayPeriodKind.FOUR_WEEKS -> R.string.period_four_weeks
    },
)

/** One date is all it takes besides the kind, and the period it leads to is shown as a check. */
@Composable
fun PayPeriodDialog(current: PayPeriod, onSave: (PayPeriod) -> Unit, onDismiss: () -> Unit) {
    val formats = LocalFormats.current
    val today = LocalDate.now()
    var kind by rememberSaveable { mutableStateOf(current.kind) }
    var start by rememberSaveable {
        val first = if (current.isCustom) checkNotNull(current.at(today).from) else today.withDayOfMonth(1)
        mutableLongStateOf(first.toEpochDay())
    }
    val chosen = PayPeriod(kind, LocalDate.ofEpochDay(start))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pay_period)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PayPeriodKind.entries.forEach { option ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(option == kind, role = Role.RadioButton) { kind = option },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(option == kind, onClick = null)
                        Text(
                            payPeriodText(option),
                            Modifier.padding(start = 16.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
                if (chosen.isCustom) {
                    DateField(
                        stringResource(R.string.period_first_day),
                        chosen.start,
                        { start = it.toEpochDay() },
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            // The dialog has the same colour as the field.
                            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
                    )
                }
                val now = chosen.at(today)
                Text(
                    stringResource(
                        R.string.period_now,
                        formats.dateRange(checkNotNull(now.from), checkNotNull(now.to)),
                    ),
                    Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(chosen)
                    onDismiss()
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
