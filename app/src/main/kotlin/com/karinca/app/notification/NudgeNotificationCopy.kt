package com.karinca.app.notification

// The user-facing text of the four nudge notifications. The user writes the app's
// Turkish copy, so each one stays null until they provide it — and while it's null that
// notification is simply never posted (same pattern as ReportNotificationCopy).
//
// channelName is user-visible too: it's how each notification type is listed (and can
// be switched off on its own) under the app's notification settings.
// Amounts arrive already formatted as Turkish lira ("₺1.250,00").
object NudgeNotificationCopy {
    data class Text(val title: String, val body: String)

    // 1. Evening: nothing logged today.
    data class EveningReminder(val channelName: String, val text: Text)

    // 2. Morning: at this pace the period ends `overshoot` over the limit.
    data class PaceWarning(val channelName: String, val text: (overshoot: String) -> Text)

    // 4. Payday: what the finished period left. `saved` > 0 uses savedText; otherwise
    // overspentText with the shortfall. `changeVsPrevious` is the difference from the
    // period before (null when there's none to compare), `improved` its direction.
    data class PeriodSummary(
        val channelName: String,
        val savedText: (saved: String, changeVsPrevious: String?, improved: Boolean?) -> Text,
        val overspentText: (shortfall: String) -> Text,
    )

    // 5. Three days before the period ends: `remaining` is what's left of the limit.
    data class ThreeDaysLeft(val channelName: String, val text: (remaining: String) -> Text)

    // TODO(copy): all four are waiting on the user's text.
    val eveningReminder: EveningReminder? = null
    val paceWarning: PaceWarning? = null
    val periodSummary: PeriodSummary? = null
    val threeDaysLeft: ThreeDaysLeft? = null

    // Whether there's anything to post at all — the permission is only asked for once
    // at least one notification can actually be sent.
    val anyReady: Boolean
        get() = eveningReminder != null || paceWarning != null || periodSummary != null || threeDaysLeft != null
}
