package com.karinca.app.notification

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NudgeScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    // Every 30 minutes, no network needed: each run only checks which notification is
    // due (NudgeRules' time windows are hours wide, so 30 minutes of drift never misses
    // one). KEEP so app starts don't keep resetting the schedule.
    fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<NudgeWorker>(30, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    private companion object {
        const val WORK_NAME = "karinca_nudges"
    }
}
