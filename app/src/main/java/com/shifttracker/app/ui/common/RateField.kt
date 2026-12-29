package com.shifttracker.app.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.shifttracker.app.R
import java.util.Currency

/** Whether [text] can be saved: a proper rate, or nothing for "the usual one". */
@Composable
fun isRateValid(text: String): Boolean =
    text.isBlank() || LocalFormats.current.parseRate(text) != null

/** Shows how the typed rate was understood, so that a misplaced comma does not go unnoticed. */
@Composable
fun RateField(
    text: String,
    onChange: (String) -> Unit,
    currency: Currency,
    /** What applies if the field is left empty. */
    whenEmpty: String,
    modifier: Modifier = Modifier,
) {
    val formats = LocalFormats.current
    val rate = formats.parseRate(text)
    val isError = text.isNotBlank() && rate == null
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.hourly_rate)) },
        suffix = { Text(currency.currencyCode) },
        supportingText = {
            Text(
                when {
                    rate != null ->
                        stringResource(R.string.rate_per_hour, formats.money(rate, currency))

                    isError -> stringResource(R.string.rate_invalid)
                    else -> whenEmpty
                },
            )
        },
        isError = isError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.fillMaxWidth(),
    )
}

/** A percentage. Empty counts as an error only once the user has typed something wrong. */
@Composable
fun PercentField(text: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val isError = text.isNotBlank() && LocalFormats.current.parsePercent(text) == null
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.extra_pay)) },
        suffix = { Text("%") },
        supportingText = {
            Text(stringResource(if (isError) R.string.percent_invalid else R.string.percent_hint))
        },
        isError = isError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.fillMaxWidth(),
    )
}
