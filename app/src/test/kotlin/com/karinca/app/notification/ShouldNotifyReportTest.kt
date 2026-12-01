package com.karinca.app.notification

import com.karinca.app.data.local.CoachTone
import com.karinca.app.data.local.entity.WeeklyReportEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ShouldNotifyReportTest {

    private val today = LocalDate.of(2026, 12, 7)

    private fun report(id: String = "r1", narration: String? = "Bu hafta iyiydi.", weekEnd: LocalDate = LocalDate.of(2026, 12, 6)) =
        WeeklyReportEntity(
            id = id,
            userId = "u1",
            weekStart = weekEnd.minusDays(6),
            weekEnd = weekEnd,
            contractVersion = "v1",
            factsJson = "{}",
            narration = narration,
            coachToneUsed = CoachTone.BALANCED,
            profileSnapshotJson = "{}",
            createdAt = Instant.EPOCH,
            updatedAt = Instant.EPOCH,
        )

    @Test
    fun `fresh narrated report is announced`() {
        assertTrue(shouldNotifyReport(report(), lastNotifiedReportId = null, lastSeenReportId = null, today = today))
    }

    @Test
    fun `only once`() {
        assertFalse(shouldNotifyReport(report(), lastNotifiedReportId = "r1", lastSeenReportId = null, today = today))
    }

    @Test
    fun `not if already opened`() {
        assertFalse(shouldNotifyReport(report(), lastNotifiedReportId = null, lastSeenReportId = "r1", today = today))
    }

    @Test
    fun `not while the narration is still being written`() {
        assertFalse(shouldNotifyReport(report(narration = null), null, null, today))
    }

    @Test
    fun `not for an old report re-downloaded after a reinstall`() {
        assertFalse(shouldNotifyReport(report(weekEnd = LocalDate.of(2026, 10, 4)), null, null, today))
    }

    @Test
    fun `nothing to announce without a report`() {
        assertFalse(shouldNotifyReport(null, null, null, today))
    }
}
