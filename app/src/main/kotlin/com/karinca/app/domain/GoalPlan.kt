package com.karinca.app.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

// Pure goal coaching math (unit-tested in GoalPlanTest). A goal's saved amount is real
// money in its Kumbara compartment; this only says how that compares to the plan and how
// much a week it would take to get there — nothing here moves money.
object GoalPlan {

    private const val EPSILON = 0.005 // half a kuruş

    data class Result(
        val saved: Double,
        val remaining: Double,
        // "Hedefe yetişmek için haftada ₺X": remaining spread over the weeks left until the
        // target date (the current, partial week counts as one). 0 once reached. Past the
        // target date it's the whole remaining amount.
        val weeklyNeeded: Double,
        val weeksLeft: Long,
        // Saved less than a steady weekly plan would have by now. Measured in whole weeks
        // since creation, so a goal is never "behind" during the week it was created and
        // the user always has the current week to catch up.
        val isBehind: Boolean,
        val isReached: Boolean,
        val isOverdue: Boolean,
    )

    fun evaluate(
        targetAmount: Double,
        saved: Double,
        startDate: LocalDate,
        targetDate: LocalDate,
        today: LocalDate,
    ): Result {
        val remaining = (targetAmount - saved).coerceAtLeast(0.0)
        val isReached = remaining <= EPSILON
        val daysLeft = ChronoUnit.DAYS.between(today, targetDate)
        val weeksLeft = if (daysLeft <= 0) 1L else ceil(daysLeft / 7.0).toLong()
        val weeklyNeeded = if (isReached) 0.0 else remaining / weeksLeft

        val totalDays = ChronoUnit.DAYS.between(startDate, targetDate).coerceAtLeast(1)
        val fullWeeksElapsed = ChronoUnit.DAYS.between(startDate, today).coerceAtLeast(0) / 7
        val plannedDays = (fullWeeksElapsed * 7).coerceAtMost(totalDays)
        val plannedByNow = targetAmount * plannedDays / totalDays

        return Result(
            saved = saved,
            remaining = if (isReached) 0.0 else remaining,
            weeklyNeeded = weeklyNeeded,
            weeksLeft = weeksLeft,
            isBehind = !isReached && saved + EPSILON < plannedByNow,
            isReached = isReached,
            isOverdue = !isReached && today.isAfter(targetDate),
        )
    }
}
