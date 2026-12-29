package com.shifttracker.app.domain

import com.shifttracker.app.model.Shift
import java.time.Duration
import java.time.Instant

/** When the user last saved a backup, and when they last put off the reminder to do so. */
data class BackupInfo(val savedAt: Instant?, val postponedAt: Instant?) {

    /**
     * Shifts exist only on this phone, so losing it would lose them. True once there are a few and
     * nothing has been done about it for a month.
     */
    fun isDue(shifts: List<Shift>, now: Instant): Boolean {
        val unsaved = shifts.filter { !it.isActive && (savedAt == null || it.start.at > savedAt) }
        if (unsaved.size < FEWEST_SHIFTS) return false
        val since = listOfNotNull(savedAt, postponedAt).maxOrNull() ?: unsaved.minOf { it.start.at }
        return now >= since.plus(INTERVAL)
    }

    private companion object {
        const val FEWEST_SHIFTS = 3
        val INTERVAL: Duration = Duration.ofDays(30)
    }
}
