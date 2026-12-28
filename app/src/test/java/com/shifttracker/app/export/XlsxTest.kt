package com.shifttracker.app.export

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class XlsxTest {

    private fun write(vararg cells: Cell): Map<String, String> {
        val out = ByteArrayOutputStream()
        val sheet = Sheet("Week 1/2: [all]", listOf(10, 10), listOf(listOf(Cell.Text("Head")), cells.toList()))
        Xlsx.write(listOf(sheet, sheet), decimals = 2, out)
        val files = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            generateSequence { zip.nextEntry }.forEach { files[it.name] = zip.readBytes().decodeToString() }
        }
        return files
    }

    @Test
    fun `every part is well-formed xml, whatever the notes contain`() {
        val files = write(Cell.Text("<b> & \"quotes\" \u0001 =1+1 \uFFFF ü 😀"))
        assertThat(files.keys).containsAtLeast(
            "[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/styles.xml",
            "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml",
        )
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        files.values.forEach { parser.parse(it.byteInputStream()) }
        val sheet = parser.parse(files.getValue("xl/worksheets/sheet1.xml").byteInputStream())
        assertThat(sheet.getElementsByTagName("t").item(1).textContent)
            .isEqualTo("<b> & \"quotes\"  =1+1  ü 😀")
        assertThat(sheet.getElementsByTagName("f").length).isEqualTo(0)
    }

    @Test
    fun `dates, times and hours are numbers Excel understands`() {
        val sheet = write(
            Cell.Date(LocalDate.of(2026, 12, 7)),
            Cell.Time(LocalDateTime.of(2026, 12, 7, 18, 0)),
            Cell.Hours(Duration.ofHours(36), sumOf = "E2:E9"),
            Cell.Amount(BigDecimal("125.290")),
        ).getValue("xl/worksheets/sheet1.xml")

        assertThat(sheet).contains("<v>46363</v>")
        assertThat(sheet).contains("<v>46363.75</v>")
        assertThat(sheet).contains("<f>SUM(E2:E9)</f><v>1.5</v>")
        assertThat(sheet).contains("<v>125.290</v>")
    }

    @Test
    fun `columns continue after Z`() {
        assertThat(listOf(0, 25, 26, 51, 52).map(Xlsx::column))
            .containsExactly("A", "Z", "AA", "AZ", "BA").inOrder()
    }
}
