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
    fun `week range runs Monday to Sunday`() {
        // 2026-12-01 is a Tuesday.
        val range = DateRanges.current(ComparisonPeriod.WEEK, today = LocalDate.of(2026, 12, 1))
        assertEquals(DateRange(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 6)), range)
    }

    @Test
    fun `previous month across a year boundary`() {
        val range = DateRanges.previous(ComparisonPeriod.MONTH, today = LocalDate.of(2027, 1, 15))
        assertEquals(DateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)), range)
    }
}
