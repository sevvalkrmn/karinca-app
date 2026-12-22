package com.karinca.app.notification

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

// Whether to ask for the notification permission now. Asked once, right after the
// user's first saved expense (they've just seen what the app tracks), only on Android
// 13+ where it's a runtime permission, and only once there's notification copy to send
// — asking with nothing to post would waste the one chance Android gives for free.
@Singleton
class NotificationPermissionGate @Inject constructor(
    @ApplicationContext private val context: Context,
    private val state: NudgeStateStore,
) {
    suspend fun shouldAsk(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (!NudgeNotificationCopy.anyReady) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return false
        return !state.permissionAsked()
    }

    suspend fun markAsked() = state.markPermissionAsked()
}
