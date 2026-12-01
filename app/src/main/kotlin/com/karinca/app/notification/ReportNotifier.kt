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
import com.karinca.app.MainActivity
import com.karinca.app.R
import com.karinca.app.data.local.entity.WeeklyReportEntity
import com.karinca.app.data.repository.AuthRepository
import com.karinca.app.data.repository.WeeklyReportRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

// The user-facing text of the "new weekly report" notification. The user writes the
// app's Turkish copy, so this stays null until they provide it — and while it's null
// ReportNotifier posts nothing. channelName is also user-visible: it's how the channel
// is listed under the app's notification settings.
object ReportNotificationCopy {
    data class Copy(val channelName: String, val title: String, val body: String)

    val current: Copy? = null
}

// Reports older than this aren't announced — e.g. after a reinstall, sync re-downloads
// the history and the latest one may be weeks old.
private const val MAX_REPORT_AGE_DAYS = 14L

// Pure so it can be unit-tested: announce the latest report only once it actually has a
// narration (an un-narrated row reads as "hazırlanıyor"), only if it's recent, and only
// if the user has neither been notified about it nor already opened it.
fun shouldNotifyReport(
    latest: WeeklyReportEntity?,
    lastNotifiedReportId: String?,
    lastSeenReportId: String?,
    today: LocalDate,
): Boolean {
    if (latest == null || latest.narration.isNullOrBlank()) return false
    if (latest.id == lastNotifiedReportId || latest.id == lastSeenReportId) return false
    return ChronoUnit.DAYS.between(latest.weekEnd, today) <= MAX_REPORT_AGE_DAYS
}

// Local notification (no Firebase): SyncWorker calls this after pulling weekly reports,
// so the report is announced the first time a background sync brings it down.
@Singleton
class ReportNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val weeklyReportRepository: WeeklyReportRepository,
) {
    // canPostNotifications() below is the permission check lint can't see through.
    @SuppressLint("MissingPermission")
    suspend fun notifyIfNewReport() {
        val copy = ReportNotificationCopy.current ?: return
        val userId = authRepository.currentUserIdOrNull() ?: return
        val latest = weeklyReportRepository.latest(userId)
        val shouldNotify = shouldNotifyReport(
            latest = latest,
            lastNotifiedReportId = weeklyReportRepository.lastNotifiedReportId(),
            lastSeenReportId = weeklyReportRepository.lastSeenReportId(),
            today = LocalDate.now(),
        )
        // Not marked as notified when the permission is missing: if the user grants it
        // later, a still-unseen report gets announced on the next sync.
        if (latest == null || !shouldNotify || !canPostNotifications()) return

        ensureChannel(copy.channelName)
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_karinca_logo)
            .setContentTitle(copy.title)
            .setContentText(copy.body)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        weeklyReportRepository.markNotified(latest.id)
    }

    // Android 13+ needs the runtime POST_NOTIFICATIONS permission. Asking for it is a
    // designed moment in the app (not here) — without it, this simply never posts.
    private fun canPostNotifications(): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannel(name: String) {
        val channel = NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private companion object {
        const val CHANNEL_ID = "weekly_report"
        const val NOTIFICATION_ID = 1001
    }
}
