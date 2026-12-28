package com.shifttracker.app.export

import com.google.common.truth.Truth.assertThat
import com.shifttracker.app.domain.ReviewReason
import com.shifttracker.app.model.ChangeKind
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
import com.shifttracker.app.model.ShiftTime
import com.shifttracker.app.model.TimeSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ExportTest {

    private val now = Instant.parse("2026-12-20T12:00:00Z")

    private val automatic = Shift(
        id = 7,
        workplaceId = 1,
        workplaceName = "Café \"Süd\", Berlin",
        zone = ZoneId.of("Europe/Berlin"),
        start = ShiftTime(
            at = Instant.parse("2026-12-07T07:57:12Z"),
            source = TimeSource.AUTOMATIC,
            detectedAt = Instant.parse("2026-12-07T07:57:12Z"),
            receivedAt = Instant.parse("2026-12-07T07:59:01Z"),
        ),
        end = ShiftTime.manual(Instant.parse("2026-12-07T16:02:00Z")),
        activeSlot = null,
        notes = "-30 min break\nsecond line",
    )
    private val change = ShiftChange(
        shiftId = 7,
        changedAt = Instant.parse("2026-12-07T17:00:00Z"),
        kind = ChangeKind.END,
        oldValue = "2026-12-07T16:10:00Z",
        newValue = "2026-12-07T16:02:00Z",
    )
    private val exported =
        ExportedShift(
            automatic, setOf(ReviewReason.START_UNCERTAIN), listOf(change),
            rate = 15_500, pay = 125_290, currency = "EUR",
        )
    private val unfinished = ExportedShift(
        automatic.copy(id = 8, end = null, workplaceName = null, notes = ""),
        emptySet(),
        emptyList(),
    )

    @Test
    fun `csv quotes special characters and keeps both saved and event times`() {
        val csv = CsvExport.write(listOf(exported), now)

        assertThat(csv).startsWith("\uFEFFShift ID,Workplace,Status,Start date,Start time")
        assertThat(csv).endsWith("\r\n")
        assertThat(csv.substringAfter("\r\n")).isEqualTo(
            "7,\"Café \"\"Süd\"\", Berlin\",Ended,2026-12-07,08:57," +
                "Automatic (location-based estimate),2026-12-07,17:02,Manual,8:05,8.08," +
                "Start time uncertain,\"'-30 min break\nsecond line\",Europe/Berlin," +
                "2026-12-07T08:57:12+01:00,2026-12-07T17:02:00+01:00," +
                "2026-12-07 08:57:12,2026-12-07 08:59:01,,,15.500,125.290,EUR\r\n",
        )
    }

    @Test
    fun `csv leaves an unknown end empty`() {
        val row = CsvExport.write(listOf(unfinished), now).split("\r\n")[1].split(",")
        assertThat(row[2]).isEqualTo("End unknown")
        assertThat(row.subList(6, 11)).containsExactly("", "", "", "", "")
        assertThat(row).hasSize(CsvExport.write(emptyList(), now).trim().split(",").size)
    }

    @Test
    fun `json holds sources, event times and the change history`() {
        val root = Json.parseToJsonElement(JsonExport.write(listOf(exported, unfinished), now))
            .jsonObject
        val (first, second) = root.getValue("shifts").jsonArray.map { it.jsonObject }
        val start = first.getValue("start").jsonObject
        fun text(name: String) = start.getValue(name).jsonPrimitive.content

        assertThat(text("source")).isEqualTo("automatic")
        assertThat(text("savedTime")).isEqualTo("2026-12-07T08:57:12+01:00")
        assertThat(text("eventReceivedAt")).isEqualTo("2026-12-07T08:59:01+01:00")
        assertThat(first.getValue("durationMinutes").jsonPrimitive.content).isEqualTo("485")
        assertThat(first.getValue("changes").jsonArray).hasSize(1)
        assertThat(second.getValue("end")).isEqualTo(JsonNull)
        assertThat(second.getValue("status").jsonPrimitive.content).isEqualTo("end_unknown")
    }
}
