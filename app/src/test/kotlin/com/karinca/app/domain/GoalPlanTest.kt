package com.karinca.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GoalPlanTest {

    private val delta = 0.0001
    private val start = LocalDate.of(2026, 12, 1)
    private val target = start.plusDays(70) // 10 weeks

    private fun plan(saved: Double, today: LocalDate, targetAmount: Double = 10_000.0) =
        GoalPlan.evaluate(targetAmount, saved, start, target, today)

    @Test
    fun `weekly amount spreads the remainder over the weeks left`() {
        val r = plan(saved = 0.0, today = start)
        assertEquals(10L, r.weeksLeft)
        assertEquals(1_000.0, r.weeklyNeeded, delta)
        assertEquals(10_000.0, r.remaining, delta)
    }

    @Test
    fun `a partial week counts as a whole week`() {
        // 66 days left → 10 weeks (9.43 rounded up), so the ask doesn't jump mid-week.
        val r = plan(saved = 1_000.0, today = start.plusDays(4))
        assertEquals(10L, r.weeksLeft)
        assertEquals(900.0, r.weeklyNeeded, delta)
    }

    @Test
    fun `never behind during the first week`() {
        assertFalse(plan(saved = 0.0, today = start.plusDays(6)).isBehind)
    }

    @Test
    fun `behind once a full week passes without saving the weekly share`() {
        assertTrue(plan(saved = 0.0, today = start.plusDays(7)).isBehind)
        assertFalse(plan(saved = 1_000.0, today = start.plusDays(7)).isBehind)
    }

    @Test
    fun `reached goal asks for nothing`() {
        val r = plan(saved = 10_000.0, today = start.plusDays(20))
        assertTrue(r.isReached)
        assertEquals(0.0, r.weeklyNeeded, delta)
        assertFalse(r.isBehind)
    }

    @Test
    fun `past the target date the whole remainder is due`() {
        val r = plan(saved = 4_000.0, today = target.plusDays(3))
        assertTrue(r.isOverdue)
        assertEquals(1L, r.weeksLeft)
        assertEquals(6_000.0, r.weeklyNeeded, delta)
    }

    @Test
    fun `saving more than the target never goes negative`() {
        val r = plan(saved = 12_000.0, today = start)
        assertEquals(0.0, r.remaining, delta)
        assertTrue(r.isReached)
    }
}
