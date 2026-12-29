package com.shifttracker.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shifttracker.app.R
import com.shifttracker.app.domain.PayRules
import com.shifttracker.app.format.Formats
import com.shifttracker.app.ui.common.ColumnPage
import com.shifttracker.app.ui.common.DropdownField
import com.shifttracker.app.ui.common.LocalFormats
import com.shifttracker.app.ui.common.PercentField
import com.shifttracker.app.ui.common.PlainCard
import com.shifttracker.app.ui.common.TimeField
import com.shifttracker.app.ui.common.appViewModel
import com.shifttracker.app.ui.common.guardedBack
import com.shifttracker.app.ui.common.jsonSaver
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.LocalTime

@Serializable
private data class RulesForm(
    val night: Boolean,
    val nightPercent: String,
    val nightFrom: Int,
    val nightTo: Int,
    val sunday: Boolean,
    val sundayPercent: String,
    val overtime: Boolean,
    val overtimePercent: String,
    val overtimeAfter: Int,
) {
    val from: LocalTime get() = LocalTime.of(nightFrom / 60, nightFrom % 60)
    val to: LocalTime get() = LocalTime.of(nightTo / 60, nightTo % 60)

    /** Null as long as a rule is on without a valid percentage. */
    fun toRules(formats: Formats): PayRules? {
        fun isMissing(on: Boolean, text: String) = on && formats.parsePercent(text) == null
        if (isMissing(night, nightPercent) || isMissing(sunday, sundayPercent)) return null
        if (isMissing(overtime, overtimePercent) || night && from == to) return null
        val result = PayRules(
            nightPercent = if (night) formats.parsePercent(nightPercent) else null,
            sundayPercent = if (sunday) formats.parsePercent(sundayPercent) else null,
            overtimePercent = if (overtime) formats.parsePercent(overtimePercent) else null,
        )
        // Details of a rule that is off are not kept, so they must not look like a change either.
        return result.copy(
            nightFrom = if (night) from else result.nightFrom,
            nightTo = if (night) to else result.nightTo,
            overtimeAfterMinutes = if (overtime) overtimeAfter else result.overtimeAfterMinutes,
        )
    }

    companion object {
        fun of(rules: PayRules, formats: Formats): RulesForm {
            fun text(percent: Long?) = percent?.let(formats::editableRate).orEmpty()
            fun minute(time: LocalTime) = time.hour * 60 + time.minute
            return RulesForm(
                rules.nightPercent != null, text(rules.nightPercent), minute(rules.nightFrom), minute(rules.nightTo),
                rules.sundayPercent != null, text(rules.sundayPercent),
                rules.overtimePercent != null, text(rules.overtimePercent), rules.overtimeAfterMinutes,
            )
        }
    }
}

private val OVERTIME_CHOICES = (8..24).map { it * 30 }

/** Extra pay that the app adds by itself. Everything is off until the user turns it on. */
@Composable
fun ExtraPayScreen(onClose: () -> Unit, viewModel: PayViewModel = appViewModel(::PayViewModel)) {
    val rates by viewModel.rates.collectAsStateWithLifecycle()
    val formats = LocalFormats.current
    var original by rememberSaveable(stateSaver = jsonSaver()) { mutableStateOf<RulesForm?>(null) }
    var edited by rememberSaveable(stateSaver = jsonSaver()) { mutableStateOf<RulesForm?>(original) }
    var keepEarlier by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(rates) {
        val rules = rates?.rules ?: return@LaunchedEffect
        if (original != null) return@LaunchedEffect
        original = RulesForm.of(rules, formats)
        edited = original
    }
    val form = edited
    val rules = form?.toRules(formats)

    ColumnPage(
        title = stringResource(R.string.auto_extra),
        onBack = guardedBack(edited != original, onClose),
        actions = {
            TextButton(
                enabled = rules != null,
                onClick = {
                    rules?.let { viewModel.setRules(it, keepEarlier) }
                    onClose()
                },
            ) { Text(stringResource(R.string.save)) }
        },
    ) {
        if (form == null) return@ColumnPage
        Text(stringResource(R.string.auto_extra_intro), style = MaterialTheme.typography.bodyLarge)
        RuleCard(
            stringResource(R.string.extra_night),
            stringResource(R.string.extra_night_text),
            form.night,
            { edited = form.copy(night = it) },
        ) {
            PercentField(form.nightPercent, { edited = form.copy(nightPercent = it) })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField(stringResource(R.string.export_from), form.from, {
                    edited = form.copy(nightFrom = it.hour * 60 + it.minute)
                }, Modifier.weight(1f))
                TimeField(stringResource(R.string.export_to), form.to, {
                    edited = form.copy(nightTo = it.hour * 60 + it.minute)
                }, Modifier.weight(1f))
            }
        }
        RuleCard(
            stringResource(R.string.extra_sunday),
            stringResource(R.string.extra_sunday_text),
            form.sunday,
            { edited = form.copy(sunday = it) },
        ) { PercentField(form.sundayPercent, { edited = form.copy(sundayPercent = it) }) }
        RuleCard(
            stringResource(R.string.extra_overtime),
            stringResource(R.string.extra_overtime_text),
            form.overtime,
            { edited = form.copy(overtime = it) },
        ) {
            PercentField(form.overtimePercent, { edited = form.copy(overtimePercent = it) })
            DropdownField(
                label = stringResource(R.string.overtime_after),
                options = (OVERTIME_CHOICES + form.overtimeAfter).distinct().sorted(),
                selected = form.overtimeAfter,
                text = { formats.duration(Duration.ofMinutes(it.toLong())) },
                onSelect = { edited = form.copy(overtimeAfter = it) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        KeepEarlierPay(keepEarlier) { keepEarlier = it }
        Text(
            stringResource(R.string.auto_extra_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RuleCard(
    title: String,
    text: String,
    isOn: Boolean,
    onSwitch: (Boolean) -> Unit,
    details: @Composable () -> Unit,
) = PlainCard {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(isOn, role = Role.Switch, onValueChange = onSwitch),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(isOn, onCheckedChange = null)
    }
    if (isOn) details()
}
