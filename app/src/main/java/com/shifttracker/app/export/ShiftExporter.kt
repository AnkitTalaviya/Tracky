package com.shifttracker.app.export

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.shifttracker.app.data.AppDatabase
import com.shifttracker.app.domain.ReviewReason
import com.shifttracker.app.domain.ShiftHistory
import com.shifttracker.app.format.Formats
import com.shifttracker.app.model.ChangeKind
import com.shifttracker.app.model.Shift
import com.shifttracker.app.model.ShiftChange
import com.shifttracker.app.pay.PayRepository
import com.shifttracker.app.plans.PlanTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

enum class ExportFormat(
    val mimeType: String,
    private val extension: String,
    private val prefix: String = "shift-history",
) {
    PDF("application/pdf", "pdf"),
    EXCEL("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx"),
    CSV("text/csv", "csv"),
    JSON("application/json", "json"),

    /** Not the history, but workplaces, schedule and pay, for another phone to import. */
    PLAN("application/json", "json", "shift-plan"),

    /** Everything in [PLAN] and all recorded shifts, to restore later. */
    BACKUP("application/json", "json", "shift-backup"),
    ;

    fun fileName(date: LocalDate): String = "$prefix-$date.$extension"
}

data class ExportedShift(
    val shift: Shift,
    val reasons: Set<ReviewReason>,
    val changes: List<ShiftChange>,
    /** Hourly rate and pay in [com.shifttracker.app.domain.Money] units, if a rate is set. */
    val rate: Long? = null,
    /** Includes [extra]. */
    val pay: Long? = null,
    val currency: String? = null,
    val extra: Long? = null,
) {
    val worked: Duration?
        get() = shift.finishedDuration()

    /** Nothing in it gives away what the shift paid, not even its change history. */
    fun withoutPay() = copy(
        shift = shift.copy(hourlyRate = null, extraPercent = null, extraAmount = null, payRules = null),
        changes = changes.filter { it.kind != ChangeKind.RATE && it.kind != ChangeKind.EXTRA },
        rate = null,
        pay = null,
        currency = null,
        extra = null,
    )
}

/** Writes the shift history to a file the user picked, or to one that another app may read. */
class ShiftExporter(
    private val context: Context,
    private val database: AppDatabase,
    private val pay: PayRepository,
    private val plans: PlanTransfer,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val sharedFiles = File(context.cacheDir, SHARED_FOLDER)

    /** Throws [IOException] if the file cannot be written. */
    suspend fun export(
        format: ExportFormat,
        file: Uri,
        period: Period = Period.ALL,
        placeKey: String? = null,
        includesPay: Boolean = false,
    ) {
        val write = prepare(format, period, placeKey, includesPay)
        withContext(Dispatchers.IO) {
            try {
                // "wt" also shortens an existing, longer file that the user chose to replace.
                val stream = context.contentResolver.openOutputStream(file, "wt")
                    ?: throw IOException("The file could not be opened")
                stream.use(write)
            } catch (e: RuntimeException) {
                // Refused access, or a storage app that failed in its own way.
                throw IOException("The file could not be written", e)
            }
        }
        if (format == ExportFormat.BACKUP) plans.backupSaved()
    }

    /**
     * Writes the file to the app's cache for the share sheet. Only the app the user picks may read
     * it, and the next one replaces it. Throws [IOException] if it cannot be written.
     */
    suspend fun fileToShare(
        format: ExportFormat,
        period: Period = Period.ALL,
        placeKey: String? = null,
        includesPay: Boolean = false,
    ): Uri {
        val write = prepare(format, period, placeKey, includesPay)
        return withContext(Dispatchers.IO) {
            deleteSharedFiles()
            if (!sharedFiles.mkdirs()) throw IOException("The folder could not be created")
            val file = File(sharedFiles, format.fileName(LocalDate.now()))
            file.outputStream().use(write)
            FileProvider.getUriForFile(context, context.packageName + ".files", file)
        }
    }

    fun deleteSharedFiles() {
        sharedFiles.deleteRecursively()
    }

    /** @param placeKey only shifts from this place, see [ShiftHistory.placeKey]. Null for all. */
    suspend fun report(
        period: Period,
        placeKey: String? = null,
        includesPay: Boolean = false,
    ): Report {
        val now = clock.instant()
        val rates = pay.currentRates()
        val all = database.shifts().all().sortedBy { it.start.at }
        // Worked out from all shifts, because one may overlap with another outside the period.
        val reasons = ShiftHistory.reviewReasons(all, now)
        val changes = database.shifts().allChanges().groupBy { it.shiftId }
        val exported = all.filter {
            ShiftHistory.dayOf(it) in period &&
                (placeKey == null || ShiftHistory.placeKey(it) == placeKey)
        }.map { shift ->
            val rate = rates.rateOf(shift)
            ExportedShift(
                shift = shift,
                reasons = reasons[shift.id].orEmpty(),
                changes = changes[shift.id].orEmpty(),
                rate = rate,
                pay = if (shift.end == null) null else rates.payOf(shift, now),
                currency = rates.currency.currencyCode
                    .takeIf { rate != null || shift.extraAmount != null },
                extra = if (shift.end == null) null else rates.extraOf(shift, now),
            )
        }
        // Days still to come may change, so like shifts they are not in the history yet.
        val daysOff = database.daysOff().all().filter {
            it.date in period && it.date <= LocalDate.now(clock.withZone(ZoneId.systemDefault())) &&
                (placeKey == null || ShiftHistory.placeKey(it) == placeKey)
        }
        return Report(
            period = period,
            shifts = if (includesPay) exported else exported.map { it.withoutPay() },
            rates = rates,
            workplaces = database.workplaces().all(),
            schedules = database.schedules().all()
                .filter { placeKey == null || placeKey == "id:${it.workplaceId}" }
                // Weekly shifts that have ended no longer describe the schedule.
                .filter { schedule -> schedule.lastDate?.let { it >= LocalDate.now() } ?: true },
            firstDayOfWeek = Formats.of(context).firstDayOfWeek,
            now = now,
            includesPay = includesPay,
            placeName = placeKey?.let {
                exported.firstOrNull()?.shift?.workplaceName ?: daysOff.firstOrNull()?.workplaceName
            },
            daysOff = daysOff,
        )
    }

    /** Collects everything first, so that a failure does not leave a half-written file. */
    private suspend fun prepare(
        format: ExportFormat,
        period: Period,
        placeKey: String?,
        includesPay: Boolean,
    ): (OutputStream) -> Unit {
        if (format == ExportFormat.PLAN || format == ExportFormat.BACKUP) {
            val text = plans.text(withShifts = format == ExportFormat.BACKUP)
            return { it.write(text.toByteArray()) }
        }
        val report = report(period, placeKey, includesPay)
        val labels = ReportLabels(context.resources)
        val formats = Formats.of(context)
        return when (format) {
            ExportFormat.PDF -> { out -> PdfExport(labels, formats).write(report, out) }
            ExportFormat.EXCEL -> { out -> ExcelExport(labels, formats).write(report, out) }
            ExportFormat.CSV -> { out ->
                out.write(CsvExport.write(report.shifts, report.now, includesPay).toByteArray())
            }

            ExportFormat.JSON -> { out ->
                out.write(JsonExport.write(
                    report.shifts, report.now, report.daysOff, report.rates.takeIf { report.includesPay },
                ).toByteArray())
            }

            ExportFormat.PLAN, ExportFormat.BACKUP -> error("Handled above")
        }
    }

    private companion object {
        /** Also named in res/xml/shared_files.xml. */
        const val SHARED_FOLDER = "shared"
    }
}
