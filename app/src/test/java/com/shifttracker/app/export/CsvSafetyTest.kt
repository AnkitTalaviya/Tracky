package com.shifttracker.app.export

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftTime
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class CsvSafetyTest {
    private val start = Instant.parse("2026-12-07T08:00:00Z")

    private fun shift(name: String, notes: String) = ExportedShift(
        Shift(
            id = 1, workplaceId = null, workplaceName = name, zone = ZoneId.of("UTC"),
            start = ShiftTime.manual(start), end = ShiftTime.manual(start.plusSeconds(3_600)),
            activeSlot = null, notes = notes,
        ),
        emptySet(), emptyList(),
    )

    /** A plain RFC 4180 reader. */
    private fun rows(text: String): List<List<String>> {
        val rows = mutableListOf(mutableListOf(""))
        var quoted = false
        var index = 0
        while (index < text.length) {
            val character = text[index]
            when {
                quoted && character == '"' && text.getOrNull(index + 1) == '"' -> {
                    rows.last()[rows.last().lastIndex] += '"'
                    index++
                }

                character == '"' -> quoted = !quoted
                quoted -> rows.last()[rows.last().lastIndex] += character
                character == ',' -> rows.last() += ""
                character == '\r' -> Unit
                character == '\n' -> rows += mutableListOf("")
                else -> rows.last()[rows.last().lastIndex] += character
            }
            index++
        }
        return rows.filter { it.size > 1 }
    }

    @Test
    fun `texts cannot break out of their cell or run as a formula`() {
        val attacks = listOf(
            "=HYPERLINK(\"http://x\",\"y\")", "+1+1", "-30 min break", "@SUM(A1)", "\t=1+1", "\r=1+1",
            "a\",\"b", "line 1\r\nline 2,=1", "  spaces  ", ",,,,", "\"",
        )
        for (attack in attacks) {
            val (header, row) = rows(CsvExport.write(listOf(shift(attack, attack)), start, includesPay = true).drop(1))
            assertThat(row).hasSize(header.size)
            for (column in listOf("Workplace", "Notes")) {
                val cell = row[header.indexOf(column)]
                assertThat(cell.removePrefix("'")).isEqualTo(attack)
                assertThat(cell.first()).isNoneOf('=', '+', '-', '@', '\t', '\r')
            }
        }
    }
}
