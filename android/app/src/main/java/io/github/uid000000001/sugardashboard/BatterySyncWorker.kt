package io.github.uid000000001.sugardashboard

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Background periodic worker (30-minute interval) that reports this Android
 * device's battery level to the Sugar Dashboard GitHub repository.
 */
class BatterySyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = SecurePrefs(applicationContext)
        if (!prefs.batteryEnabled) {
            return@withContext Result.success()
        }

        val reporter = BatteryReporter(applicationContext, prefs)
        val result = reporter.report(force = false)
        if (result.ok) Result.success() else Result.retry()
    }

    companion object {
        private const val WORK_NAME = "sugar_dashboard_battery_sync"

        fun syncSchedule(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                manager.cancelUniqueWork(WORK_NAME)
                return
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<BatterySyncWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            manager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
