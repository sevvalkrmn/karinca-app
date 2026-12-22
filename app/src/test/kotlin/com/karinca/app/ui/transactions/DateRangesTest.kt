package com.karinca.app.ui.transactions

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class DateRangesTest {

    @Test
    fun `month range of a backdated day is that day's month`() {
        // A 31 October expense entered on 2 November must be checked against October's limit.
        val range = DateRanges.current(ComparisonPeriod.MONTH, today = LocalDate.of(2026, 10, 31))
        assertEquals(DateRange(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31)), range)
    }

    @Test
    fun `month is the budget period for a payday other than the 1st`() {
        val today = LocalDate.of(2026, 12, 22)
        assertEquals(
            DateRange(LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 14)),
            DateRanges.current(ComparisonPeriod.MONTH, today, incomeDayOfMonth = 15),
        )
        assertEquals(
            DateRange(LocalDate.of(2026, 11, 15), LocalDate.of(2026, 12, 14)),
            DateRanges.previous(ComparisonPeriod.MONTH, today, incomeDayOfMonth = 15),
        )
    }

    @Test
    fun `previous month with payday 1 is the previous calendar month`() {
        assertEquals(
            DateRange(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28)),
            DateRanges.previous(ComparisonPeriod.MONTH, LocalDate.of(2026, 3, 10)),
        )
    }

    @Test
    fun `week range runs Monday to Sunday`() {
        // 2026-12-01 is a Tuesday.
        val range = DateRanges.current(ComparisonPeriod.WEEK, today = LocalDate.of(2026, 12, 1))
        assertEquals(DateRange(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 6)), range)
    }

    @Test
    fun `payday 1 budget period is the calendar month`() {
        val range = DateRanges.budgetPeriod(LocalDate.of(2026, 12, 1), incomeDayOfMonth = 1)
        assertEquals(DateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)), range)
    }

    @Test
    fun `before this month's payday the period started last month`() {
        val range = DateRanges.budgetPeriod(LocalDate.of(2026, 12, 3), incomeDayOfMonth = 15)
        assertEquals(DateRange(LocalDate.of(2026, 11, 15), LocalDate.of(2026, 12, 14)), range)
    }

    @Test
    fun `on payday a new period starts`() {
        val range = DateRanges.budgetPeriod(LocalDate.of(2026, 12, 15), incomeDayOfMonth = 15)
        assertEquals(DateRange(LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 14)), range)
    }

    @Test
    fun `payday 31 clamps to short months`() {
        // February 2027 has 28 days: the 31st payday lands on 28 Feb.
        val feb = DateRanges.budgetPeriod(LocalDate.of(2027, 3, 10), incomeDayOfMonth = 31)
        assertEquals(DateRange(LocalDate.of(2027, 2, 28), LocalDate.of(2027, 3, 30)), feb)
        val jan = DateRanges.budgetPeriod(LocalDate.of(2027, 2, 27), incomeDayOfMonth = 31)
        assertEquals(DateRange(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 27)), jan)
    }

    @Test
    fun `previous month across a year boundary`() {
        val range = DateRanges.previous(ComparisonPeriod.MONTH, today = LocalDate.of(2027, 1, 15))
        assertEquals(DateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)), range)
    }
}
