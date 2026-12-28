package com.shifttracker.app.export

import java.io.OutputStream
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

sealed interface Cell {
    data object Empty : Cell

    data class Text(val text: String, val bold: Boolean = false, val wraps: Boolean = false) : Cell

    data class Date(val date: LocalDate) : Cell

    /** Shows the time of day only. The date is in the value, so differences across midnight work. */
    data class Time(val time: LocalDateTime) : Cell

    /** @param sumOf cells such as "E2:E9". Excel then keeps the total up to date. */
    data class Hours(val duration: Duration, val bold: Boolean = false, val sumOf: String? = null) :
        Cell

    data class Amount(val value: BigDecimal, val bold: Boolean = false, val sumOf: String? = null) :
        Cell

    data class Count(val value: Int, val bold: Boolean = false) : Cell
}

/** @param widths column widths in characters. The first row is the header and stays in view. */
class Sheet(val name: String, val widths: List<Int>, val rows: List<List<Cell>>)

/**
 * Writes an Excel workbook.
 *
 * An .xlsx file is a zip of a few XML files. The app needs only a handful of cell types, so writing
 * them here saves a library many times the size of the app.
 */
object Xlsx {
    private const val HEADER = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" + "\n"
    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val RELATIONS =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PACKAGE = "http://schemas.openxmlformats.org/package/2006"
    private const val SHEET_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml"
    private const val SECONDS_PER_DAY = 86_400L
    private const val LONGEST_TEXT = 32_767

    /** Excel counts days from here. */
    private val DAY_ZERO: LocalDate = LocalDate.of(1899, 12, 30)

    // Positions in cellXfs below.
    private const val PLAIN = 0
    private const val BOLD = 1
    private const val DATE = 2
    private const val TIME = 3
    private const val HOURS = 4
    private const val HOURS_BOLD = 5
    private const val AMOUNT = 6
    private const val AMOUNT_BOLD = 7
    private const val WRAPPED = 8

    /** @param decimals digits after the decimal point of amounts. */
    fun write(sheets: List<Sheet>, decimals: Int, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            fun add(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write((HEADER + content).toByteArray())
                zip.closeEntry()
            }
            add("[Content_Types].xml", contentTypes(sheets.size))
            add(
                "_rels/.rels",
                """<Relationships xmlns="$PACKAGE/relationships"><Relationship Id="rId1" """ +
                    """Type="$RELATIONS/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            )
            add("xl/workbook.xml", workbook(sheets))
            add("xl/_rels/workbook.xml.rels", workbookRelations(sheets.size))
            add("xl/styles.xml", styles(decimals))
            sheets.forEachIndexed { index, sheet ->
                add("xl/worksheets/sheet${index + 1}.xml", worksheet(sheet))
            }
        }
    }

    /** "A" for 0, "AA" for 26. */
    fun column(index: Int): String =
        (if (index >= 26) column(index / 26 - 1) else "") + ('A' + index % 26)

    private fun contentTypes(sheets: Int) = buildString {
        append("""<Types xmlns="$PACKAGE/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        append("""<Override PartName="/xl/workbook.xml" ContentType="$SHEET_TYPE.sheet.main+xml"/>""")
        append("""<Override PartName="/xl/styles.xml" ContentType="$SHEET_TYPE.styles+xml"/>""")
        for (number in 1..sheets) {
            append("""<Override PartName="/xl/worksheets/sheet$number.xml" """)
            append("""ContentType="$SHEET_TYPE.worksheet+xml"/>""")
        }
        append("</Types>")
    }

    private fun workbook(sheets: List<Sheet>) = buildString {
        append("""<workbook xmlns="$MAIN" xmlns:r="$RELATIONS"><sheets>""")
        sheets.forEachIndexed { index, sheet ->
            val number = index + 1
            append("""<sheet name="${escape(sheetName(sheet.name))}" sheetId="$number" r:id="rId$number"/>""")
        }
        append("</sheets></workbook>")
    }

    /** Excel refuses files whose sheet names are long or contain these characters. */
    private fun sheetName(name: String) = name.map { if (it in "[]:*?/\\'") ' ' else it }
        .joinToString("").take(31)

    private fun workbookRelations(sheets: Int) = buildString {
        append("""<Relationships xmlns="$PACKAGE/relationships">""")
        for (number in 1..sheets) {
            append("""<Relationship Id="rId$number" Type="$RELATIONS/worksheet" """)
            append("""Target="worksheets/sheet$number.xml"/>""")
        }
        append("""<Relationship Id="rId${sheets + 1}" Type="$RELATIONS/styles" Target="styles.xml"/>""")
        append("</Relationships>")
    }

    private fun styles(decimals: Int): String {
        val amount = "#,##0" + if (decimals > 0) "." + "0".repeat(decimals) else ""
        fun format(number: Int, font: Int = 0, extra: String = "/>") =
            """<xf numFmtId="$number" fontId="$font" fillId="0" borderId="0" xfId="0" """ +
                """applyNumberFormat="1" applyFont="1"$extra"""
        val top = """ applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf>"""
        return """<styleSheet xmlns="$MAIN"><numFmts count="4">""" +
            """<numFmt numFmtId="164" formatCode="yyyy\-mm\-dd"/>""" +
            """<numFmt numFmtId="165" formatCode="hh:mm"/>""" +
            """<numFmt numFmtId="166" formatCode="[h]:mm"/>""" +
            """<numFmt numFmtId="167" formatCode="$amount"/></numFmts>""" +
            """<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font>""" +
            """<font><b/><sz val="11"/><name val="Calibri"/></font></fonts>""" +
            """<fills count="2"><fill><patternFill patternType="none"/></fill>""" +
            """<fill><patternFill patternType="gray125"/></fill></fills>""" +
            """<borders count="1"><border/></borders>""" +
            """<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""" +
            """<cellXfs count="9">""" +
            format(0) + format(0, font = 1) + format(164) + format(165) +
            format(166) + format(166, font = 1) + format(167) + format(167, font = 1) +
            format(0, extra = top) +
            "</cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/>" +
            "</cellStyles></styleSheet>"
    }

    private fun worksheet(sheet: Sheet) = buildString {
        append("""<worksheet xmlns="$MAIN"><sheetViews><sheetView workbookViewId="0">""")
        append("""<pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>""")
        append("</sheetView></sheetViews><cols>")
        sheet.widths.forEachIndexed { index, width ->
            val number = index + 1
            append("""<col min="$number" max="$number" width="$width" customWidth="1"/>""")
        }
        append("</cols><sheetData>")
        sheet.rows.forEachIndexed { rowIndex, cells ->
            append("""<row r="${rowIndex + 1}">""")
            cells.forEachIndexed { index, cell -> append(cell, column(index) + (rowIndex + 1)) }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    private fun StringBuilder.append(cell: Cell, position: String) {
        when (cell) {
            Cell.Empty -> Unit
            is Cell.Text -> if (cell.text.isNotEmpty()) {
                val style = if (cell.bold) BOLD else if (cell.wraps) WRAPPED else PLAIN
                append("""<c r="$position" s="$style" t="inlineStr"><is>""")
                append("""<t xml:space="preserve">${escape(cell.text.take(LONGEST_TEXT))}</t></is></c>""")
            }

            is Cell.Date -> number(position, DATE, days(cell.date).toString())
            is Cell.Time -> number(
                position,
                TIME,
                fraction(days(cell.time.toLocalDate()), cell.time.toLocalTime().toSecondOfDay().toLong()),
            )

            is Cell.Hours -> number(
                position,
                if (cell.bold) HOURS_BOLD else HOURS,
                fraction(0, cell.duration.seconds),
                cell.sumOf,
            )

            is Cell.Amount -> number(
                position,
                if (cell.bold) AMOUNT_BOLD else AMOUNT,
                cell.value.toPlainString(),
                cell.sumOf,
            )

            is Cell.Count -> number(position, if (cell.bold) BOLD else PLAIN, cell.value.toString())
        }
    }

    private fun StringBuilder.number(
        position: String,
        style: Int,
        value: String,
        sumOf: String? = null,
    ) {
        append("""<c r="$position" s="$style">""")
        if (sumOf != null) append("<f>SUM($sumOf)</f>")
        append("<v>$value</v></c>")
    }

    private fun days(date: LocalDate): Long = ChronoUnit.DAYS.between(DAY_ZERO, date)

    private fun fraction(days: Long, seconds: Long): String =
        (days + seconds / SECONDS_PER_DAY.toDouble()).toBigDecimal().toPlainString()

    private fun escape(text: String) = buildString {
        for (character in text) {
            when {
                character == '&' -> append("&amp;")
                character == '<' -> append("&lt;")
                character == '>' -> append("&gt;")
                character == '"' -> append("&quot;")
                // Not allowed in XML at all. One of them would make the whole file unreadable.
                character < ' ' && character !in "\t\n\r" -> Unit
                character == '\uFFFE' || character == '\uFFFF' -> Unit
                else -> append(character)
            }
        }
    }
}
