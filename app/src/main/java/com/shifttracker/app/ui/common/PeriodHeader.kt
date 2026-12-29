package com.shifttracker.app.ui.common

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.shifttracker.app.R

/** The week or month on show, between arrows to the one before and after. Null turns one off. */
@Composable
fun PeriodHeader(title: String, onEarlier: (() -> Unit)?, onLater: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ onEarlier?.invoke() }, enabled = onEarlier != null) {
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                stringResource(R.string.earlier),
                Modifier.rotate(180f),
            )
        }
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        IconButton({ onLater?.invoke() }, enabled = onLater != null) {
            Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.later))
        }
    }
}
