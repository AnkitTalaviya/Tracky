package com.shifttracker.app.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

val ColorScheme.cardContainer: Color
    get() = if (background.luminance() > 0.5f) surfaceContainerLowest else surfaceContainer

@Composable
fun PlainCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.cardContainer,
    ) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), content = content)
    }
}

class CardAction(val label: String, val onClick: () -> Unit)

enum class NoticeTone { INFO, ATTENTION, PROBLEM }

/** Something the user should know, with what can be done about it. */
@Composable
fun NoticeCard(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    tone: NoticeTone = NoticeTone.INFO,
    @DrawableRes icon: Int? = null,
    primary: CardAction? = null,
    secondary: CardAction? = null,
    tertiary: CardAction? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        NoticeTone.INFO -> scheme.cardContainer to scheme.onSurface
        NoticeTone.ATTENTION -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        NoticeTone.PROBLEM -> scheme.errorContainer to scheme.onErrorContainer
    }
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = container,
        contentColor = content,
    ) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) {
            icon?.let { Icon(painterResource(it), contentDescription = null) }
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (primary != null || secondary != null) {
                    FlowRow(
                        Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        primary?.let {
                            val colors = if (tone == NoticeTone.INFO) {
                                ButtonDefaults.buttonColors()
                            } else {
                                ButtonDefaults.buttonColors(content, container)
                            }
                            Button(it.onClick, colors = colors) { Text(it.label) }
                        }
                        listOfNotNull(secondary, tertiary).forEach {
                            val color = if (tone == NoticeTone.INFO) scheme.primary else content
                            TextButton(
                                it.onClick,
                                colors = ButtonDefaults.textButtonColors(contentColor = color),
                            ) { Text(it.label) }
                        }
                    }
                }
            }
        }
    }
}

/** What an empty screen is for and how to begin. */
@Composable
fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    action: CardAction? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        action?.let {
            Button(it.onClick, Modifier.padding(top = 8.dp)) { Text(it.label) }
        }
    }
}
