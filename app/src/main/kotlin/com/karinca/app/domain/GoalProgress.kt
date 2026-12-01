package com.karinca.app.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit

// Pure version of the daily goal ratchet (GoalRepository.evaluateProgress persists the
// result). Unit-tested in GoalProgressTest.
object GoalProgress {

    // Tolerance for the per-day comparison: dailyRate is target / days, so summing it back
    // up accumulates tiny floating-point error that must not mark an exactly-funded day
    // as uncovered.
    private const val EPSILON = 1e-6

    data class Input(
        val id: String,
        val startDate: LocalDate,
        val targetDate: LocalDate,
        val targetAmount: Double,
        val currentAmount: Double,
        val lastEvaluatedDate: LocalDate?,
    )

    data class Result(
        val id: String,
        val currentAmount: Double,
        val lastEvaluatedDate: LocalDate?,
        // The available money couldn't back every elapsed day. The goal is kept as-is and
        // simply paused: the uncovered days stay unconfirmed and are caught up on a later
        // run once there's money for them again. A goal is never deleted for this.
        val isBehind: Boolean,
    )

    // Goals must be passed oldest first: they share one running pool, so an older goal's
    // confirmed amount is never double-claimed by a newer one.
    fun evaluate(goals: List<Input>, availableBalance: Double, today: LocalDate): List<Result> {
        var remaining = availableBalance
        return goals.map { goal ->
            val totalDays = ChronoUnit.DAYS.between(goal.startDate, goal.targetDate).coerceAtLeast(1)
            val dailyRate = goal.targetAmount / totalDays
            val daysElapsed = ChronoUnit.DAYS.between(goal.startDate, today).coerceIn(0, totalDays)
            val lastEvaluated = goal.lastEvaluatedDate ?: goal.startDate
            val daysConfirmed = ChronoUnit.DAYS.between(goal.startDate, lastEvaluated)

            // What this goal already confirmed is still held by it.
            remaining -= goal.currentAmount

            var confirmedAmount = goal.currentAmount
            var newLastEvaluated = goal.lastEvaluatedDate
            var dayNum = daysConfirmed + 1
            while (dayNum <= daysElapsed && remaining + EPSILON >= dailyRate) {
                remaining -= dailyRate
                confirmedAmount += dailyRate
                newLastEvaluated = goal.startDate.plusDays(dayNum)
                dayNum++
            }

            Result(
                id = goal.id,
                currentAmount = confirmedAmount,
                lastEvaluatedDate = newLastEvaluated,
                isBehind = dayNum <= daysElapsed,
            )
        }
    }
}
