package com.shifttracker.app.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shifttracker.app.R

/** One entry of a [RowGroup]. */
class GroupRow(
    val title: String,
    val detail: String? = null,
    @param:DrawableRes val icon: Int? = null,
    /** Shown at the end of the row, next to an arrow if the row can be tapped. */
    val value: String? = null,
    val checked: Boolean? = null,
    val isWarning: Boolean = false,
    val isDestructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: (() -> Unit)? = null,
)

/** Related rows on one card, as in Android's own settings. */
@Composable
fun RowGroup(rows: List<GroupRow>, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        rows.forEachIndexed { index, row -> GroupItem(row, index, rows.size) }
    }
}

@Composable
private fun GroupItem(row: GroupRow, index: Int, count: Int) {
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    val colors = groupItemColors()
    val accent = when {
        row.isDestructive -> MaterialTheme.colorScheme.error
        row.isWarning -> MaterialTheme.colorScheme.tertiary
        else -> Color.Unspecified
    }
    val leading: @Composable (() -> Unit)? = row.icon?.let { icon ->
        {
            val tint = if (!row.enabled) {
                LocalContentColor.current
            } else if (accent == Color.Unspecified) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                accent
            }
            Icon(painterResource(icon), contentDescription = null, tint = tint)
        }
    }
    val detail: @Composable (() -> Unit)? = row.detail?.let { { Text(it) } }
    val title: @Composable () -> Unit = {
        Text(row.title, color = if (row.isDestructive) accent else Color.Unspecified)
    }
    val onClick = row.onClick
    when {
        row.checked != null && onClick != null -> SegmentedListItem(
            checked = row.checked,
            onCheckedChange = { onClick() },
            shapes = shapes,
            modifier = Modifier.semantics { role = Role.Switch },
            enabled = row.enabled,
            colors = colors,
            leadingContent = leading,
            supportingContent = detail,
            trailingContent = {
                Switch(checked = row.checked, onCheckedChange = null, enabled = row.enabled)
            },
            verticalAlignment = Alignment.CenterVertically,
            content = title,
        )

        onClick != null -> SegmentedListItem(
            onClick = onClick,
            shapes = shapes,
            enabled = row.enabled,
            colors = colors,
            leadingContent = leading,
            supportingContent = detail,
            trailingContent = { Trailing(row.value, showArrow = !row.isDestructive) },
            verticalAlignment = Alignment.CenterVertically,
            content = title,
        )

        else -> SegmentedListItem(
            shapes = shapes,
            colors = colors,
            leadingContent = leading,
            supportingContent = detail,
            trailingContent = row.value?.let { { Trailing(it, showArrow = false) } },
            verticalAlignment = Alignment.CenterVertically,
            content = title,
        )
    }
}

@Composable
private fun Trailing(value: String?, showArrow: Boolean) {
    if (value != null) {
        Text(
            value,
            Modifier.widthIn(max = 140.dp),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.End,
        )
    } else if (showArrow) {
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null)
    }
}

/** White cards on the tinted page in light mode, raised ones in dark mode. */
@Composable
fun groupItemColors() = ListItemDefaults.segmentedColors(
    containerColor = MaterialTheme.colorScheme.cardContainer,
    disabledContainerColor = MaterialTheme.colorScheme.cardContainer,
    selectedContainerColor = MaterialTheme.colorScheme.cardContainer,
    selectedContentColor = MaterialTheme.colorScheme.onSurface,
    selectedLeadingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    selectedSupportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)
