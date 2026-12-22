package com.karinca.app.notification

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

// When each local "nudge" notification is due. Pure — no Android, no clock, no
// database — so every rule is unit-tested; NudgeWorker only gathers the numbers and
// posts. All amounts are computed here deterministically; the copy only shows them.
//
// Shared rules: nothing is ever sent between 22:00 and 09:00, and each notification
// has its own once-per-day / week / budget-period cap, kept in NudgeStateStore.
object NudgeRules {

    private val QUIET_FROM: LocalTime = LocalTime.of(22, 0)
    private val QUIET_UNTIL: LocalTime = LocalTime.of(9, 0)
    private val EVENING_FROM: LocalTime = LocalTime.of(20, 30)
    private val MORNING_UNTIL: LocalTime = LocalTime.of(12, 0)

    // The pace warning needs this many full days of the period behind it — fewer is
    // too little data to extrapolate from honestly.
    const val PACE_MIN_DAYS = 5
    const val PACE_REPEAT_DAYS = 7L
    // Overshoots under this share of the limit are noise, not worth a notification.
    private const val PACE_MIN_SHARE_OF_LIMIT = 0.05

    // After this many days without a logged transaction the reminder drops to every
    // other day, so it never turns into daily nagging.
    private const val REMINDER_BACKOFF_AFTER_DAYS = 3L

    fun isQuietHours(time: LocalTime): Boolean = time >= QUIET_FROM || time < QUIET_UNTIL

    // ---- 1. Evening log reminder ----
    // From 20:30 (until quiet hours), only on a day with nothing logged, once a day.
    // lastLogDate = the day the user last logged anything themselves (null = never).
    fun shouldSendEveningReminder(
        now: LocalDateTime,
        loggedToday: Boolean,
        lastLogDate: LocalDate?,
        lastSentDate: LocalDate?,
    ): Boolean {
        val today = now.toLocalDate()
        if (now.toLocalTime() < EVENING_FROM || isQuietHours(now.toLocalTime())) return false
        if (loggedToday || lastSentDate == today) return false
        val quietDays = lastLogDate?.let { ChronoUnit.DAYS.between(it, today) }
        val backingOff = quietDays == null || quietDays > REMINDER_BACKOFF_AFTER_DAYS
        return !(backingOff && lastSentDate == today.minusDays(1))
    }

    // ---- 2. Pace warning ----
    // Spending so far (through yesterday) projected to the end of the budget period.
    // Only the everyday ("variable") part is extrapolated; fixed amounts — automatic
    // recurring payments, onboarding's "already spent" — count once, plus the recurring
    // payments still due before the period ends.
    data class PaceInput(
        val today: LocalDate,
        val periodFrom: LocalDate,
        val periodTo: LocalDate,
        val limit: Double,
        val variableSpentBeforeToday: Double,
        val fixedSpentBeforeToday: Double,
        val fixedStillDue: Double,
    )

    // How much the period will end over the limit at this pace, rounded up to ₺10;
    // null when there's nothing to warn about.
    fun paceOvershoot(input: PaceInput): Double? = with(input) {
        if (limit <= 0.0) return null
        val daysElapsed = ChronoUnit.DAYS.between(periodFrom, today)
        if (daysElapsed < PACE_MIN_DAYS) return null
        val spentSoFar = variableSpentBeforeToday + fixedSpentBeforeToday
        // Already over: the overspend dialog has said so; a forecast adds nothing.
        if (spentSoFar >= limit) return null
        val periodDays = ChronoUnit.DAYS.between(periodFrom, periodTo) + 1
        val projected = variableSpentBeforeToday / daysElapsed * periodDays + fixedSpentBeforeToday + fixedStillDue
        val overshoot = projected - limit
        if (overshoot < limit * PACE_MIN_SHARE_OF_LIMIT) return null
        return ceil(overshoot / 10.0) * 10.0
    }

    // Mornings only (09:00–12:00), at most once a week.
    fun shouldSendPaceWarning(now: LocalDateTime, overshoot: Double?, lastSentDate: LocalDate?): Boolean {
        if (overshoot == null) return false
        if (!isMorning(now.toLocalTime())) return false
        return lastSentDate == null || ChronoUnit.DAYS.between(lastSentDate, now.toLocalDate()) >= PACE_REPEAT_DAYS
    }

    // Recurring expenses (by day of month) that will still land between today and the
    // period's end, today included: the server creates today's at 06:00, and the
    // spending passed in stops at yesterday, so counting it here never doubles it.
    fun recurringStillDue(
        today: LocalDate,
        periodTo: LocalDate,
        recurring: List<Pair<Int, Double>>, // dayOfMonth to amount
    ): Double {
        var total = 0.0
        var month = YearMonth.from(today)
        while (!month.atDay(1).isAfter(periodTo)) {
            for ((day, amount) in recurring) {
                val date = month.atDay(day.coerceIn(1, month.lengthOfMonth()))
                if (!date.isBefore(today) && !date.isAfter(periodTo)) total += amount
            }
            month = month.plusMonths(1)
        }
        return total
    }

    // ---- 4. Budget period summary ----
    // What the finished period left the user with: income minus spending, plus income
    // sent straight to the Kumbara. Negative means the period cost more than it brought.
    fun periodSaved(income: Double, expense: Double, kumbaraDeposits: Double): Double =
        income - expense + kumbaraDeposits

    // On payday or the two days after (in case the phone was off), in daytime, once per
    // period — and only if the user actually logged spending in it: with nothing logged,
    // "you saved your whole salary" would be a lie.
    fun shouldSendPeriodSummary(
        now: LocalDateTime,
        currentPeriodFrom: LocalDate,
        previousPeriodHadLoggedSpending: Boolean,
        lastSummarizedPeriodFrom: LocalDate?,
    ): Boolean {
        val today = now.toLocalDate()
        if (isQuietHours(now.toLocalTime())) return false
        if (today.isBefore(currentPeriodFrom) || today.isAfter(currentPeriodFrom.plusDays(2))) return false
        if (!previousPeriodHadLoggedSpending) return false
        return lastSummarizedPeriodFrom != currentPeriodFrom
    }

    // ---- 5. Three days left ----
    // What's left of the limit when three days of the period remain (today included);
    // the day after still catches it if the phone was off. Null when not due or nothing
    // is left (then it's not encouragement, it's the overspend dialog's job).
    fun threeDaysLeftRemaining(
        now: LocalDateTime,
        periodFrom: LocalDate,
        periodTo: LocalDate,
        limit: Double,
        spentSoFar: Double,
        lastSentPeriodFrom: LocalDate?,
    ): Double? {
        val today = now.toLocalDate()
        if (isQuietHours(now.toLocalTime())) return null
        if (limit <= 0.0 || lastSentPeriodFrom == periodFrom) return null
        val daysLeft = ChronoUnit.DAYS.between(today, periodTo) + 1
        if (daysLeft !in 2..3) return null
        val remaining = limit - spentSoFar
        return if (remaining > 0.0) remaining else null
    }

    private fun isMorning(time: LocalTime): Boolean = !isQuietHours(time) && time < MORNING_UNTIL
}
