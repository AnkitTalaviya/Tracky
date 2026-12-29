package com.shifttracker.app.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.shifttracker.app.R
import com.shifttracker.app.domain.Place

/** Chooses one workplace or all of them. Null stands for all. */
@Composable
fun PlaceFilter(
    places: List<Place>,
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val all = stringResource(R.string.all_workplaces)
    val none = stringResource(R.string.no_workplace)
    val current = places.firstOrNull { it.key == selected }
    Box(modifier) {
        FilterChip(
            selected = current != null,
            onClick = { open = true },
            label = {
                Text(
                    if (current == null) all else current.name ?: none,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
        )
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                text = { Text(all) },
                onClick = {
                    open = false
                    onSelect(null)
                },
            )
            places.forEach { place ->
                DropdownMenuItem(
                    text = { Text(place.name ?: none) },
                    onClick = {
                        open = false
                        onSelect(place.key)
                    },
                )
            }
        }
    }
}
