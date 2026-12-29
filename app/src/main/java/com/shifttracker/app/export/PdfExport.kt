package com.shifttracker.app.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import android.text.TextUtils
import com.shifttracker.app.R
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.DayOff
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource
import java.io.OutputStream
import java.time.Duration
import java.time.ZoneId

/** The history as a table to print or hand in. Sizes are in points, 72 to the inch. */
class PdfExport(private val labels: ReportLabels, private val formats: Formats) {

    private class Column(val label: String, val left: Float, val right: Float, val alignEnd: Boolean)

    /** Something of a fixed height. Blocks are stacked, and a page ends where the next will not fit. */
    private class Block(
        val height: Float,
        /** Keeps a week's title from standing alone at the foot of a page. */
        val keepWithNext: Boolean = false,
        val draw: Canvas.(top: Float) -> Unit,
    )

    private val title = paint(20f, bold = true)
    private val subtitle = paint(10f, color = MUTED)
    private val heading = paint(9f, bold = true, color = MUTED)
    private val body = paint(10f)
    private val strong = paint(10f, bold = true)
    private val small = paint(8f, color = MUTED)
    private val line = Paint().apply { color = LINE; strokeWidth = 0.5f }

    fun write(report: Report, out: OutputStream) {
        val columns = columns(report)
        val pages = paginate(blocks(report, columns))
        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, blocks ->
                val info = PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, index + 1).create()
                val page = document.startPage(info)
                var top = MARGIN
                if (index > 0) {
                    drawHeadings(page.canvas, columns, top)
                    top += HEADING_HEIGHT
                }
                for (block in blocks) {
                    block.draw(page.canvas, top)
                    top += block.height
                }
                val number = labels.of(R.string.report_page, index + 1, pages.size)
                page.canvas.end(number, RIGHT, HEIGHT - MARGIN / 2, small)
                document.finishPage(page)
            }
            document.writeTo(out)
        } finally {
            document.close()
        }
    }

    private fun columns(report: Report): List<Column> = if (report.showsPay) {
        listOf(
            Column(labels[R.string.report_date], MARGIN, 125f, false),
            Column(labels[R.string.workplace], 130f, 285f, false),
            Column(labels[R.string.start], 290f, 345f, true),
            Column(labels[R.string.end], 350f, 405f, true),
            Column(labels[R.string.report_hours], 410f, 455f, true),
            Column(
                labels.withUnit(R.string.pay, report.rates.currency.currencyCode),
                460f, RIGHT, true,
            ),
        )
    } else {
        listOf(
            Column(labels[R.string.report_date], MARGIN, 125f, false),
            Column(labels[R.string.workplace], 130f, 355f, false),
            Column(labels[R.string.start], 360f, 420f, true),
            Column(labels[R.string.end], 425f, 485f, true),
            Column(labels[R.string.report_hours], 490f, RIGHT, true),
        )
    }

    private fun blocks(report: Report, columns: List<Column>): List<Block> = buildList {
        add(Block(TITLE_HEIGHT) { top ->
            drawText(labels[R.string.report_title], MARGIN, top + 18f, title)
            drawText(periodText(report), MARGIN, top + 36f, subtitle)
            val created = formats.fullDate(report.now.atZone(ZoneId.systemDefault()).toLocalDate())
            drawText(labels.of(R.string.report_created, created), MARGIN, top + 50f, subtitle)
        })
        add(Block(HEADING_HEIGHT, keepWithNext = true) { top -> drawHeadings(this, columns, top) })
        for (week in report.weeks) {
            add(Block(WEEK_HEIGHT, keepWithNext = true) { top ->
                val range = formats.dateRange(week.firstDay, week.firstDay.plusDays(6))
                drawText(range, MARGIN, top + 16f, strong)
                drawTotals(columns, top + 16f, formats.clockDuration(week.worked), amount(week.pay, report))
            })
            // Oldest first, and a day off before what was worked on it all the same.
            val rows = week.daysOff.map { it.date to row(it, report, columns) } +
                week.shifts.map { ShiftHistory.dayOf(it.shift) to row(it, report, columns) }
            rows.sortedBy { (date, _) -> date }.forEach { (_, row) -> add(row) }
        }
        add(Block(TOTAL_HEIGHT) { top ->
            drawLine(MARGIN, top + 8f, RIGHT, top + 8f, Paint(line).apply { strokeWidth = 1.5f })
            drawText(labels[R.string.total], MARGIN, top + 26f, strong)
            drawTotals(columns, top + 26f, formats.clockDuration(report.worked), amount(report.pay, report))
        })
        val notes = buildList {
            if (report.shifts.any { it.isEstimate }) add(labels[R.string.report_estimate_note])
            if (report.shifts.any { it.shift.isActive || it.shift.isEndMissing }) {
                add(labels[R.string.report_open_note])
            }
            if (report.showsPay) add(labels[R.string.pay_note])
        }
        notes.forEach { note -> add(Block(12f) { top -> drawText(note, MARGIN, top + 10f, small) }) }
    }

    private fun row(day: DayOff, report: Report, columns: List<Column>): Block {
        val title = listOfNotNull(labels[dayOffLabel(day.kind)], day.workplaceName).joinToString(" · ")
        val paid = if (day.paidMinutes == 0) labels[R.string.off_unpaid]
        else labels.of(R.string.off_paid, formats.duration(day.paid))
        return Block(ROW_HEIGHT + 11f) { top ->
            drawLine(MARGIN, top, RIGHT, top, line)
            val base = top + 13f
            val cells = listOf(
                formats.day(day.date, today = day.date), title, "", "", "",
                amount(report.rates.payOf(day), report),
            )
            columns.zip(cells).forEach { (column, text) -> cell(column, text, base, body) }
            drawText(paid, columns[1].left, base + 11f, small)
        }
    }

    private fun row(exported: ExportedShift, report: Report, columns: List<Column>): Block {
        val shift = exported.shift
        val details = buildList {
            exported.reasons.forEach { add(labels.reason(it)) }
            if (shift.breakMinutes > 0) {
                add(labels.of(R.string.break_of, formats.duration(Duration.ofMinutes(shift.breakMinutes.toLong()))))
            }
            exported.extra?.let {
                add(labels.of(R.string.extra_of, formats.money(it, report.rates.currency)))
            }
            if (shift.notes.isNotBlank()) add(shift.notes.replace(Regex("\\s+"), " "))
        }.joinToString(" · ")
        val height = if (details.isEmpty()) ROW_HEIGHT else ROW_HEIGHT + 11f
        return Block(height) { top ->
            drawLine(MARGIN, top, RIGHT, top, line)
            val base = top + 13f
            val date = shift.start.at.atZone(shift.zone).toLocalDate()
            val cells = listOf(
                formats.day(date, today = date),
                shift.workplaceName ?: labels[R.string.no_workplace],
                time(shift.start, shift.zone),
                shift.end?.let { time(it, shift.zone) } ?: endText(shift),
                exported.worked?.let(formats::clockDuration) ?: "–",
                amount(exported.pay, report),
            )
            columns.zip(cells).forEach { (column, text) -> cell(column, text, base, body) }
            if (details.isNotEmpty()) {
                val left = columns[1].left
                drawText(fitted(details, small, RIGHT - left), left, base + 11f, small)
            }
        }
    }

    private fun Canvas.drawTotals(columns: List<Column>, base: Float, hours: String, pay: String) {
        cell(columns[4], hours, base, strong)
        columns.getOrNull(5)?.let { cell(it, pay, base, strong) }
    }

    private fun drawHeadings(canvas: Canvas, columns: List<Column>, top: Float) =
        columns.forEach { canvas.cell(it, it.label, top + 12f, heading) }

    private fun paginate(blocks: List<Block>): List<List<Block>> {
        val pages = mutableListOf(mutableListOf<Block>())
        var used = 0f
        blocks.forEachIndexed { index, block ->
            // A title moves to the next page together with what follows it.
            var needed = block.height
            var next = index
            while (blocks[next].keepWithNext && next < blocks.lastIndex) needed += blocks[++next].height
            val room = HEIGHT - 2 * MARGIN - if (pages.size > 1) HEADING_HEIGHT else 0f
            if (used + needed > room && used > 0f) {
                pages += mutableListOf<Block>()
                used = 0f
            }
            pages.last() += block
            used += block.height
        }
        return pages
    }

    private fun periodText(report: Report): String {
        val days = report.shifts.map { ShiftHistory.dayOf(it.shift) } + report.daysOff.map { it.date }
        val from = report.period.from ?: days.minOrNull()
        val to = report.period.to ?: days.maxOrNull()
        if (from == null || to == null) return labels[R.string.no_shifts]
        val range = labels.of(R.string.time_range, formats.fullDate(from), formats.fullDate(to))
        return listOfNotNull(range, report.placeName).joinToString(" · ")
    }

    private fun time(time: ShiftTime, zone: ZoneId): String {
        val mark = if (time.source == TimeSource.AUTOMATIC) ESTIMATE else ""
        return mark + formats.time(time.at, zone)
    }

    private fun endText(shift: Shift) = if (shift.isActive) "…" else "?"

    private fun amount(amount: Long?, report: Report): String =
        amount?.let { formats.amount(it, report.rates.currency) } ?: "–"

    private val ExportedShift.isEstimate: Boolean
        get() = shift.start.source == TimeSource.AUTOMATIC ||
            shift.end?.source == TimeSource.AUTOMATIC

    private fun Canvas.cell(column: Column, text: String, base: Float, paint: TextPaint) {
        val shown = fitted(text, paint, column.right - column.left)
        if (column.alignEnd) end(shown, column.right, base, paint)
        else drawText(shown, column.left, base, paint)
    }

    private fun Canvas.end(text: String, right: Float, base: Float, paint: Paint) =
        drawText(text, right - paint.measureText(text), base, paint)

    private fun fitted(text: String, paint: TextPaint, width: Float): String =
        TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END).toString()

    private fun paint(size: Float, bold: Boolean = false, color: Int = Color.BLACK) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

    private companion object {
        // A4. Printers in countries that use Letter scale it to fit.
        const val WIDTH = 595
        const val HEIGHT = 842
        const val MARGIN = 40f
        const val RIGHT = WIDTH - MARGIN
        const val TITLE_HEIGHT = 72f
        const val HEADING_HEIGHT = 20f
        const val WEEK_HEIGHT = 24f
        const val ROW_HEIGHT = 20f
        const val TOTAL_HEIGHT = 44f
        const val MUTED = 0xFF55605B.toInt()
        const val LINE = 0xFFC4CCC8.toInt()
        const val ESTIMATE = "≈ "
    }
}
