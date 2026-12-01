package com.karinca.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GoalProgressTest {

    private val delta = 0.0001
    private val start = LocalDate.of(2026, 11, 1)

    // 3.000 over 30 days → 100 per day.
    private fun goal(
        id: String = "g1",
        currentAmount: Double = 0.0,
        lastEvaluatedDate: LocalDate? = null,
        startDate: LocalDate = start,
    ) = GoalProgress.Input(
        id = id,
        startDate = startDate,
        targetDate = startDate.plusDays(30),
        targetAmount = 3_000.0,
        currentAmount = currentAmount,
        lastEvaluatedDate = lastEvaluatedDate,
    )

    @Test
    fun `nothing is confirmed on the creation day`() {
        val result = GoalProgress.evaluate(listOf(goal()), availableBalance = 10_000.0, today = start).single()
        assertEquals(0.0, result.currentAmount, delta)
        assertNull(result.lastEvaluatedDate)
        assertFalse(result.isBehind)
    }

    @Test
    fun `fully funded days are confirmed`() {
        val result = GoalProgress.evaluate(listOf(goal()), 10_000.0, start.plusDays(5)).single()
        assertEquals(500.0, result.currentAmount, delta)
        assertEquals(start.plusDays(5), result.lastEvaluatedDate)
        assertFalse(result.isBehind)
    }

    @Test
    fun `short on money pauses the goal instead of deleting it`() {
        // Only 250 available: two days fit, the rest stay unconfirmed.
        val result = GoalProgress.evaluate(listOf(goal()), 250.0, start.plusDays(5)).single()
        assertEquals(200.0, result.currentAmount, delta)
        assertEquals(start.plusDays(2), result.lastEvaluatedDate)
        assertTrue(result.isBehind)
    }

    @Test
    fun `paused goal catches up once money is back`() {
        val paused = goal(currentAmount = 200.0, lastEvaluatedDate = start.plusDays(2))
        val result = GoalProgress.evaluate(listOf(paused), 10_000.0, start.plusDays(5)).single()
        assertEquals(500.0, result.currentAmount, delta)
        assertEquals(start.plusDays(5), result.lastEvaluatedDate)
        assertFalse(result.isBehind)
    }

    @Test
    fun `balance below confirmed amount keeps progress and marks behind`() {
        val g = goal(currentAmount = 500.0, lastEvaluatedDate = start.plusDays(5))
        val result = GoalProgress.evaluate(listOf(g), 100.0, start.plusDays(6)).single()
        assertEquals(500.0, result.currentAmount, delta)
        assertEquals(start.plusDays(5), result.lastEvaluatedDate)
        assertTrue(result.isBehind)
    }

    @Test
    fun `older goal is funded first from the shared pool`() {
        val older = goal(id = "old")
        val newer = goal(id = "new")
        val results = GoalProgress.evaluate(listOf(older, newer), 500.0, start.plusDays(5))
        assertEquals(500.0, results[0].currentAmount, delta)
        assertFalse(results[0].isBehind)
        assertEquals(0.0, results[1].currentAmount, delta)
        assertTrue(results[1].isBehind)
    }

    @Test
    fun `progress stops at the target date`() {
        val result = GoalProgress.evaluate(listOf(goal()), 100_000.0, start.plusDays(90)).single()
        assertEquals(3_000.0, result.currentAmount, delta)
        assertEquals(start.plusDays(30), result.lastEvaluatedDate)
    }

    @Test
    fun `exactly enough money covers the day despite rounding`() {
        // 1.000 over 3 days → 333.33… per day; exactly 1.000 must confirm all three.
        val g = GoalProgress.Input("g", start, start.plusDays(3), 1_000.0, 0.0, null)
        val result = GoalProgress.evaluate(listOf(g), 1_000.0, start.plusDays(3)).single()
        assertEquals(1_000.0, result.currentAmount, delta)
        assertFalse(result.isBehind)
    }
}
