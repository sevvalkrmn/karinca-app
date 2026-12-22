package com.karinca.app.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.karinca.app.MainActivity
import com.karinca.app.R
import com.karinca.app.data.local.CategoryKind
import com.karinca.app.data.local.RecurringDestination
import com.karinca.app.data.local.ReferenceType
import com.karinca.app.data.local.dao.PiggyBankEntryDao
import com.karinca.app.data.local.dao.ProfileDao
import com.karinca.app.data.local.dao.RecurringPaymentDao
import com.karinca.app.data.local.dao.TransactionDao
import com.karinca.app.data.local.entity.ProfileEntity
import com.karinca.app.data.repository.AuthRepository
import com.karinca.app.ui.transactions.DateRange
import com.karinca.app.ui.transactions.DateRanges
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.text.NumberFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

// Runs every 30 minutes (NudgeScheduler) and posts whichever nudge notification is due
// now — NudgeRules decides, from local Room data only (offline-first; no network, no
// LLM). A notification whose copy hasn't been written yet is skipped entirely.
@HiltWorker
class NudgeWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val authRepository: AuthRepository,
    private val profileDao: ProfileDao,
    private val transactionDao: TransactionDao,
    private val piggyBankEntryDao: PiggyBankEntryDao,
    private val recurringPaymentDao: RecurringPaymentDao,
    private val state: NudgeStateStore,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!canPostNotifications()) return Result.success()
        val userId = authRepository.currentUserIdOrNull() ?: return Result.success()
        val profile = profileDao.get(userId) ?: return Result.success()
        val now = LocalDateTime.now()
        // Each one on its own: a failure in one must not silence the others.
        runCatchingNonCancel { eveningReminder(userId, now) }
        runCatchingNonCancel { paceWarning(userId, profile, now) }
        runCatchingNonCancel { periodSummary(userId, profile, now) }
        runCatchingNonCancel { threeDaysLeft(userId, profile, now) }
        return Result.success()
    }

    private suspend fun eveningReminder(userId: String, now: LocalDateTime) {
        val copy = NudgeNotificationCopy.eveningReminder ?: return
        val today = now.toLocalDate()
        val lastLogDate = transactionDao.lastUserLoggedAt(userId)?.atZone(ZoneId.systemDefault())?.toLocalDate()
        val due = NudgeRules.shouldSendEveningReminder(
            now = now,
            loggedToday = lastLogDate == today,
            lastLogDate = lastLogDate,
            lastSentDate = state.date(NudgeStateStore.Key.EVENING_REMINDER_SENT),
        )
        if (!due) return
        post(Channel.EVENING_REMINDER, copy.channelName, copy.text)
        state.setDate(NudgeStateStore.Key.EVENING_REMINDER_SENT, today)
    }

    private suspend fun paceWarning(userId: String, profile: ProfileEntity, now: LocalDateTime) {
        val copy = NudgeNotificationCopy.paceWarning ?: return
        if (profile.referenceType != ReferenceType.LIMIT) return
        val today = now.toLocalDate()
        val period = DateRanges.budgetPeriod(today, profile.incomeDayOfMonth)
        val yesterday = today.minusDays(1)
        val recurring = recurringPaymentDao.observeActive(userId).first()
            .filter { it.type == CategoryKind.EXPENSE && it.destination == RecurringDestination.BUDGET }
            .map { it.dayOfMonth to it.amount }
        val overshoot = NudgeRules.paceOvershoot(
            NudgeRules.PaceInput(
                today = today,
                periodFrom = period.from,
                periodTo = period.to,
                limit = profile.referenceAmount,
                variableSpentBeforeToday = transactionDao.totalWithoutSources(userId, CategoryKind.EXPENSE, period.from, yesterday, FIXED_SOURCES),
                fixedSpentBeforeToday = transactionDao.totalWithSources(userId, CategoryKind.EXPENSE, period.from, yesterday, FIXED_SOURCES),
                fixedStillDue = NudgeRules.recurringStillDue(today, period.to, recurring),
            )
        )
        if (!NudgeRules.shouldSendPaceWarning(now, overshoot, state.date(NudgeStateStore.Key.PACE_WARNING_SENT))) return
        post(Channel.PACE_WARNING, copy.channelName, copy.text(money(overshoot!!)))
        state.setDate(NudgeStateStore.Key.PACE_WARNING_SENT, today)
    }

    private suspend fun periodSummary(userId: String, profile: ProfileEntity, now: LocalDateTime) {
        val copy = NudgeNotificationCopy.periodSummary ?: return
        val today = now.toLocalDate()
        val current = DateRanges.budgetPeriod(today, profile.incomeDayOfMonth)
        val previous = DateRanges.budgetPeriod(current.from.minusDays(1), profile.incomeDayOfMonth)
        val due = NudgeRules.shouldSendPeriodSummary(
            now = now,
            currentPeriodFrom = current.from,
            previousPeriodHadLoggedSpending =
                transactionDao.countUserLogged(userId, CategoryKind.EXPENSE, previous.from, previous.to) > 0,
            lastSummarizedPeriodFrom = state.date(NudgeStateStore.Key.PERIOD_SUMMARY_PERIOD),
        )
        if (!due) return

        val saved = saved(userId, previous)
        val beforeThat = DateRanges.budgetPeriod(previous.from.minusDays(1), profile.incomeDayOfMonth)
        val comparable = transactionDao.countUserLogged(userId, CategoryKind.EXPENSE, beforeThat.from, beforeThat.to) > 0
        val change = if (comparable) saved - saved(userId, beforeThat) else null
        val text = if (saved > 0.0) {
            copy.savedText(money(saved), change?.let { money(abs(it)) }, change?.let { it >= 0.0 })
        } else {
            copy.overspentText(money(abs(saved)))
        }
        post(Channel.PERIOD_SUMMARY, copy.channelName, text)
        state.setDate(NudgeStateStore.Key.PERIOD_SUMMARY_PERIOD, current.from)
    }

    private suspend fun saved(userId: String, period: DateRange): Double {
        val zone = ZoneId.systemDefault()
        return NudgeRules.periodSaved(
            income = transactionDao.observeTotal(userId, CategoryKind.INCOME, period.from, period.to).first(),
            expense = transactionDao.observeTotal(userId, CategoryKind.EXPENSE, period.from, period.to).first(),
            kumbaraDeposits = piggyBankEntryDao.manualDepositsBetween(
                userId,
                period.from.atStartOfDay(zone).toInstant(),
                period.to.plusDays(1).atStartOfDay(zone).toInstant(),
            ),
        )
    }

    private suspend fun threeDaysLeft(userId: String, profile: ProfileEntity, now: LocalDateTime) {
        val copy = NudgeNotificationCopy.threeDaysLeft ?: return
        if (profile.referenceType != ReferenceType.LIMIT) return
        val period = DateRanges.budgetPeriod(now.toLocalDate(), profile.incomeDayOfMonth)
        val remaining = NudgeRules.threeDaysLeftRemaining(
            now = now,
            periodFrom = period.from,
            periodTo = period.to,
            limit = profile.referenceAmount,
            spentSoFar = transactionDao.observeTotal(userId, CategoryKind.EXPENSE, period.from, period.to).first(),
            lastSentPeriodFrom = state.date(NudgeStateStore.Key.THREE_DAYS_LEFT_PERIOD),
        ) ?: return
        post(Channel.THREE_DAYS_LEFT, copy.channelName, copy.text(money(remaining)))
        state.setDate(NudgeStateStore.Key.THREE_DAYS_LEFT_PERIOD, period.from)
    }

    // canPostNotifications() in doWork is the permission check lint can't see through.
    @SuppressLint("MissingPermission")
    private fun post(channel: Channel, channelName: String, text: NudgeNotificationCopy.Text) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channel.id, channelName, NotificationManager.IMPORTANCE_DEFAULT))
        val openApp = PendingIntent.getActivity(
            applicationContext,
            channel.notificationId,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(applicationContext, channel.id)
            .setSmallIcon(R.drawable.ic_karinca_logo)
            .setContentTitle(text.title)
            .setContentText(text.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.body))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(applicationContext).notify(channel.notificationId, notification)
    }

    private fun canPostNotifications(): Boolean {
        if (!NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private suspend fun runCatchingNonCancel(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Skipped this round; the next run (30 minutes later) tries again.
        }
    }

    // One channel per type, so each can be switched off on its own in Android settings.
    private enum class Channel(val id: String, val notificationId: Int) {
        EVENING_REMINDER("nudge_evening_reminder", 2001),
        PACE_WARNING("nudge_pace_warning", 2002),
        PERIOD_SUMMARY("nudge_period_summary", 2003),
        THREE_DAYS_LEFT("nudge_three_days_left", 2004),
    }

    private companion object {
        // Transaction sources that are fixed amounts, not everyday spending pace.
        val FIXED_SOURCES = listOf("auto_recurring_payment", "onboarding_already_spent")

        val currency: NumberFormat by lazy { NumberFormat.getCurrencyInstance(Locale("tr", "TR")) }

        fun money(amount: Double): String = currency.format(amount)
    }
}
