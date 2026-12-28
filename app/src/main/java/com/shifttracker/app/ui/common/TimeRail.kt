package com.shifttracker.app.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shifttracker.app.R
import com.shifttracker.app.model.TimeSource

/** A stretch of time on a rail. Positions run from 0 (left edge) to 1 (right edge). */
data class RailSpan(
    val from: Float,
    val to: Float,
    /** Draws a marker at that end: hollow for a location estimate, solid for a manual time. */
    val fromSource: TimeSource? = null,
    val toSource: TimeSource? = null,
)

data class RailColors(val track: Color, val fill: Color, val surface: Color)

/**
 * A line of time: [tracks] is what was planned, [fills] is what was worked.
 *
 * It only illustrates. The exact times always stand next to it as text, so it has no description of
 * its own for screen readers.
 */
@Composable
fun TimeRail(
    tracks: List<RailSpan>,
    fills: List<RailSpan>,
    colors: RailColors,
    modifier: Modifier = Modifier,
    thickness: Dp = 6.dp,
) {
    Canvas(modifier.fillMaxWidth().height(if (thickness > 8.dp) thickness else 14.dp)) {
        tracks.forEach { drawSpan(it, colors.track, thickness) }
        fills.forEach { span ->
            // Next to a marker, a stretch shorter than the marker would only leave a sliver.
            val length = kotlin.math.abs(positionOf(span.to) - positionOf(span.from))
            if (span.fromSource == null || length > MarkerSpace.toPx() * 2) {
                drawSpan(span, colors.fill, thickness)
            }
            span.fromSource?.let { drawMarker(positionOf(span.from), it, colors) }
            span.toSource?.let { drawMarker(positionOf(span.to), it, colors) }
        }
    }
}

private val MarkerRadius = 5.dp

/** The marker with the gap around it. */
private val MarkerSpace = MarkerRadius + 2.dp

/** Markers stay fully inside the canvas, so the usable width is a little shorter. */
private fun DrawScope.positionOf(fraction: Float): Float {
    val inset = MarkerSpace.toPx()
    val x = inset + fraction.coerceIn(0f, 1f) * (size.width - 2 * inset)
    return if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
}

private fun DrawScope.drawSpan(span: RailSpan, color: Color, thickness: Dp) {
    val height = thickness.toPx()
    val a = positionOf(span.from)
    val b = positionOf(span.to)
    // Even a very short stretch stays visible as a dot.
    val width = kotlin.math.abs(b - a).coerceAtLeast(height)
    drawRoundRect(
        color = color,
        topLeft = Offset(minOf(a, b), center.y - height / 2),
        size = Size(width, height),
        cornerRadius = CornerRadius(height / 2),
    )
}

private fun DrawScope.drawMarker(x: Float, source: TimeSource, colors: RailColors) =
    drawMarker(Offset(x, center.y), source, colors.fill, colors.surface)

private fun DrawScope.drawMarker(center: Offset, source: TimeSource, color: Color, surface: Color) {
    val radius = MarkerRadius.toPx()
    drawCircle(surface, MarkerSpace.toPx(), center)
    when (source) {
        TimeSource.MANUAL -> drawCircle(color, radius, center)
        TimeSource.AUTOMATIC -> {
            val stroke = 2.5.dp.toPx()
            drawCircle(color, radius - stroke / 2, center, style = Stroke(stroke))
        }
    }
}

/** Says next to a time how it was recorded. */
@Composable
fun SourceMarker(source: TimeSource, modifier: Modifier = Modifier, color: Color? = null) {
    val fill = color ?: MaterialTheme.colorScheme.primary
    Canvas(modifier.size(14.dp)) { drawMarker(center, source, fill, Color.Transparent) }
}

@Composable
fun SourceLabel(source: TimeSource, modifier: Modifier = Modifier, color: Color? = null) {
    Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        SourceMarker(source, color = color)
        Text(
            stringResource(
                when (source) {
                    TimeSource.AUTOMATIC -> R.string.source_automatic
                    TimeSource.MANUAL -> R.string.source_manual
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Explains the two markers. */
@Composable
fun SourceLegend(modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        SourceLabel(TimeSource.AUTOMATIC)
        SourceLabel(TimeSource.MANUAL)
    }
}
