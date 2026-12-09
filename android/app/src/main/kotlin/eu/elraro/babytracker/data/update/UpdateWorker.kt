package eu.elraro.babytracker.data.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import eu.elraro.babytracker.R
import eu.elraro.babytracker.surfaces.AppText
import eu.elraro.babytracker.surfaces.Notifications
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** The daily check, only while it is turned on and only with a connection. */
@Singleton
class UpdateScheduler
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun enable() {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS).setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun checkNow() {
            val request = OneTimeWorkRequestBuilder<UpdateWorker>().setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, request)
        }

        fun disable() {
            WorkManager.getInstance(context).cancelUniqueWork(DAILY)
            WorkManager.getInstance(context).cancelUniqueWork(NOW)
        }

        private companion object {
            const val DAILY = "update-check-daily"
            const val NOW = "update-check-now"
        }
    }

/** Checks, and announces a newer release once per release. */
class UpdateWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun checker(): UpdateChecker

        fun store(): UpdateStore
    }

    override suspend fun doWork(): Result {
        val deps = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java)
        val store = deps.store()
        // Turned off since it was scheduled: do nothing.
        if (!store.state.first().enabled) return Result.success()
        return when (deps.checker().check()) {
            UpdateChecker.Outcome.FAILED -> Result.retry()
            // Nothing published (GitHub answers 404 until the first release): tomorrow's run asks again.
            UpdateChecker.Outcome.UP_TO_DATE, UpdateChecker.Outcome.NO_RELEASE -> Result.success()
            UpdateChecker.Outcome.NEWER -> {
                val state = store.state.first()
                val tag = state.latest
                if (tag != null && tag != state.notified) {
                    announce(applicationContext, tag)
                    store.setNotified(tag)
                }
                Result.success()
            }
        }
    }

    private fun announce(
        context: Context,
        tag: String,
    ) {
        val text = AppText.context(context)
        val open =
            PendingIntent.getActivity(
                context,
                0,
                Intent(Intent.ACTION_VIEW, UpdateChecker.releasePage(tag).toUri()),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val builder =
            NotificationCompat
                .Builder(context, Notifications.CHANNEL_UPDATES)
                .setSmallIcon(R.drawable.ic_stat_reminder)
                .setContentTitle(text.getString(R.string.update_available_title, tag.removePrefix("v")))
                .setContentText(text.getString(R.string.update_available_text))
                .setAutoCancel(true)
                .setContentIntent(open)
        Notifications.post(context, Notifications.ID_UPDATE, builder)
    }
}
