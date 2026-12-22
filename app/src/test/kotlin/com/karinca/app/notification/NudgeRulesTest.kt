package com.karinca.app.notification

import com.karinca.app.notification.NudgeRules.PaceInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class NudgeRulesTest {

    private val today = LocalDate.of(2026, 12, 22)
    private fun at(hour: Int, minute: Int = 0, day: LocalDate = today) = LocalDateTime.of(day, java.time.LocalTime.of(hour, minute))

    // ---- evening reminder ----

    @Test
    fun `evening reminder goes out after 20_30 on a day with nothing logged`() {
        assertTrue(NudgeRules.shouldSendEveningReminder(at(20, 45), loggedToday = false, lastLogDate = today.minusDays(1), lastSentDate = null))
    }

    @Test
    fun `evening reminder is silent before 20_30, in quiet hours, or once logged`() {
        assertFalse(NudgeRules.shouldSendEveningReminder(at(20, 0), false, today.minusDays(1), null))
        assertFalse(NudgeRules.shouldSendEveningReminder(at(22, 15), false, today.minusDays(1), null))
        assertFalse(NudgeRules.shouldSendEveningReminder(at(21, 0), loggedToday = true, lastLogDate = today, lastSentDate = null))
    }

    @Test
    fun `evening reminder goes out at most once a day`() {
        assertFalse(NudgeRules.shouldSendEveningReminder(at(21, 0), false, today.minusDays(1), lastSentDate = today))
    }

    @Test
    fun `after three quiet days the reminder drops to every other day`() {
        val lastLog = today.minusDays(5)
        assertFalse(NudgeRules.shouldSendEveningReminder(at(21, 0), false, lastLog, lastSentDate = today.minusDays(1)))
        assertTrue(NudgeRules.shouldSendEveningReminder(at(21, 0), false, lastLog, lastSentDate = today.minusDays(2)))
        // Still within three days: daily.
        assertTrue(NudgeRules.shouldSendEveningReminder(at(21, 0), false, today.minusDays(2), lastSentDate = today.minusDays(1)))
    }

    // ---- pace warning ----

    private fun pace(
        today: LocalDate = this.today,
        variable: Double,
        fixed: Double = 0.0,
        due: Double = 0.0,
        limit: Double = 15_000.0,
    ) = PaceInput(today, LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 14), limit, variable, fixed, due)

    @Test
    fun `pace projects only everyday spending and rounds the overshoot up to 10`() {
        // 7 days in, 4.000 everyday spending -> 4000/7*31 = 17.714,28 projected; plus 0 fixed.
        assertEquals(2_720.0, NudgeRules.paceOvershoot(pace(variable = 4_000.0))!!, 0.001)
    }

    @Test
    fun `fixed payments count once, not extrapolated`() {
        // Rent of 6.000 on day 1 would project to 26.571 if extrapolated; counted once it stays under.
        assertNull(NudgeRules.paceOvershoot(pace(variable = 1_500.0, fixed = 6_000.0)))
    }

    @Test
    fun `recurring payments still due count toward the projection`() {
        assertEquals(2_360.0, NudgeRules.paceOvershoot(pace(variable = 2_000.0, due = 8_500.0))!!, 0.001)
    }

    @Test
    fun `no pace warning in the first days, when already over, or for a tiny overshoot`() {
        assertNull(NudgeRules.paceOvershoot(pace(today = LocalDate.of(2026, 12, 18), variable = 9_000.0)))
        assertNull(NudgeRules.paceOvershoot(pace(variable = 15_500.0)))
        // 3.400/7*31 = 15.057: 57 over a 15.000 limit is under 5%.
        assertNull(NudgeRules.paceOvershoot(pace(variable = 3_400.0)))
    }

    @Test
    fun `pace warning is a morning thing, at most weekly`() {
        assertTrue(NudgeRules.shouldSendPaceWarning(at(9, 30), 1_000.0, lastSentDate = null))
        assertFalse(NudgeRules.shouldSendPaceWarning(at(13, 0), 1_000.0, lastSentDate = null))
        assertFalse(NudgeRules.shouldSendPaceWarning(at(9, 30), 1_000.0, lastSentDate = today.minusDays(6)))
        assertTrue(NudgeRules.shouldSendPaceWarning(at(9, 30), 1_000.0, lastSentDate = today.minusDays(7)))
        assertFalse(NudgeRules.shouldSendPaceWarning(at(9, 30), null, lastSentDate = null))
    }

    @Test
    fun `recurring still due spans the month boundary of the period`() {
        // Period ends 14 Jan: a payment on the 25th lands on 25 Dec; one on the 10th on 10 Jan;
        // one on the 20th (20 Dec) is before today's 22nd and already counted as spent.
        val due = NudgeRules.recurringStillDue(today, LocalDate.of(2027, 1, 14), listOf(25 to 100.0, 10 to 50.0, 20 to 999.0))
        assertEquals(150.0, due, 0.001)
    }

    // ---- period summary ----

    @Test
    fun `period saved adds income sent straight to the Kumbara`() {
        assertEquals(6_500.0, NudgeRules.periodSaved(income = 20_000.0, expense = 14_500.0, kumbaraDeposits = 1_000.0), 0.001)
    }

    @Test
    fun `period summary goes out on payday or the two days after, once`() {
        val payday = LocalDate.of(2026, 12, 15)
        assertTrue(NudgeRules.shouldSendPeriodSummary(at(10, 0, payday), payday, true, lastSummarizedPeriodFrom = LocalDate.of(2026, 11, 15)))
        assertTrue(NudgeRules.shouldSendPeriodSummary(at(10, 0, payday.plusDays(2)), payday, true, null))
        assertFalse(NudgeRules.shouldSendPeriodSummary(at(10, 0, payday.plusDays(3)), payday, true, null))
        assertFalse(NudgeRules.shouldSendPeriodSummary(at(10, 0, payday), payday, true, lastSummarizedPeriodFrom = payday))
        assertFalse(NudgeRules.shouldSendPeriodSummary(at(7, 0, payday), payday, true, null))
    }

    @Test
    fun `no period summary when nothing was logged in it`() {
        val payday = LocalDate.of(2026, 12, 15)
        assertFalse(NudgeRules.shouldSendPeriodSummary(at(10, 0, payday), payday, previousPeriodHadLoggedSpending = false, lastSummarizedPeriodFrom = null))
    }

    // ---- three days left ----

    private val from = LocalDate.of(2026, 12, 15)
    private val to = LocalDate.of(2027, 1, 14)

    @Test
    fun `three days left reports what's left of the limit`() {
        assertEquals(850.0, NudgeRules.threeDaysLeftRemaining(at(10, 0, LocalDate.of(2027, 1, 12)), from, to, 15_000.0, 14_150.0, null)!!, 0.001)
        // Caught up the next day if missed.
        assertEquals(850.0, NudgeRules.threeDaysLeftRemaining(at(10, 0, LocalDate.of(2027, 1, 13)), from, to, 15_000.0, 14_150.0, null)!!, 0.001)
    }

    @Test
    fun `three days left is silent too early, too late, when over, or once sent`() {
        assertNull(NudgeRules.threeDaysLeftRemaining(at(10, 0, LocalDate.of(2027, 1, 11)), from, to, 15_000.0, 1_000.0, null))
        assertNull(NudgeRules.threeDaysLeftRemaining(at(10, 0, to), from, to, 15_000.0, 1_000.0, null))
        assertNull(NudgeRules.threeDaysLeftRemaining(at(10, 0, LocalDate.of(2027, 1, 12)), from, to, 15_000.0, 15_200.0, null))
        assertNull(NudgeRules.threeDaysLeftRemaining(at(10, 0, LocalDate.of(2027, 1, 12)), from, to, 15_000.0, 1_000.0, lastSentPeriodFrom = from))
        assertNull(NudgeRules.threeDaysLeftRemaining(at(23, 0, LocalDate.of(2027, 1, 12)), from, to, 15_000.0, 1_000.0, null))
    }
}
