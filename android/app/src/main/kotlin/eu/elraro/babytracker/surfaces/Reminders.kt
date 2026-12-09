package eu.elraro.babytracker.surfaces

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.TimeSource
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local reminders. Alarms are inexact on purpose (no exact-alarm permission): Android may
 * deliver them a few minutes late while the phone dozes, which is fine for a reminder.
 */
@Singleton
class Reminders
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val time: TimeSource,
    ) {
        private val alarms get() = context.getSystemService(AlarmManager::class.java)

        /** Replaces every pending alarm with [plan]. */
        fun schedule(plan: List<PlannedReminder>) {
            val manager = alarms ?: return
            manager.cancel(alarm(ReminderKind.BOTTLE))
            manager.cancel(alarm(ReminderKind.SLEEP))
            // Every slot, so that a reminder removed in Settings stops too.
            repeat(SurfaceSettings.MAX_MEDICINE_REMINDERS) { manager.cancel(alarm(ReminderKind.MEDICINE, it)) }
            plan.forEach {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it.at.toEpochMilli(), alarm(it.kind, it.slot))
            }
        }

        /** Removes reminders that no longer apply, e.g. after a bottle was logged. */
        fun withdraw(state: SurfaceState) {
            val now = time.now()
            val zone = time.zone()
            if (!ReminderPlan.stillDue(ReminderKind.BOTTLE, state, now, zone)) {
                Notifications.cancel(context, Notifications.ID_BOTTLE_REMINDER)
            }
            if (!ReminderPlan.stillDue(ReminderKind.SLEEP, state, now, zone)) {
                Notifications.cancel(context, Notifications.ID_SLEEP_REMINDER)
            }
            // Given (on this phone or the other), or removed: the notification goes.
            repeat(SurfaceSettings.MAX_MEDICINE_REMINDERS) { slot ->
                if (!ReminderPlan.stillDue(ReminderKind.MEDICINE, state, now, zone, slot)) {
                    Notifications.cancel(context, Notifications.ID_MEDICINE_REMINDER + slot)
                }
            }
        }

        fun show(
            kind: ReminderKind,
            state: SurfaceState,
            slot: Int = 0,
        ) {
            val text = AppText.context(context)
            val formatters = AppText.formatters(text, time.zone())
            val builder =
                NotificationCompat
                    .Builder(context, Notifications.CHANNEL_REMINDERS)
                    .setSmallIcon(R.drawable.ic_stat_reminder)
                    .setAutoCancel(true)
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    // Times and amounts stay off a locked screen.
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setContentIntent(Notifications.openApp(context))
            when (kind) {
                ReminderKind.BOTTLE -> {
                    val bottle = state.lastBottle ?: return
                    val since = Duration.between(bottle.startedAt, time.now())
                    builder
                        .setContentTitle(text.getString(R.string.notif_bottle_title, AppText.duration(text, since)))
                        .setContentText(
                            text.getString(
                                R.string.notif_bottle_text,
                                formatters.time(bottle.startedAt),
                                bottle.amountMl ?: 0,
                            ),
                        )
                    Notifications.post(context, Notifications.ID_BOTTLE_REMINDER, builder)
                }
                ReminderKind.SLEEP -> {
                    val estimate = state.nextSleep ?: return
                    val start = estimate.windowStart?.let(Instant::parse) ?: return
                    val end = estimate.windowEnd?.let(Instant::parse) ?: return
                    builder
                        .setContentTitle(text.getString(R.string.notif_sleep_window_title))
                        .setContentText(
                            text.getString(
                                R.string.notif_sleep_window_text,
                                formatters.time(start),
                                formatters.time(end),
                            ),
                        )
                    Notifications.post(context, Notifications.ID_SLEEP_REMINDER, builder)
                }
                ReminderKind.MEDICINE -> {
                    val reminder = state.settings.medicineReminders.getOrNull(slot) ?: return
                    builder
                        .setContentTitle(
                            state.babyNames[reminder.babyId]?.let { baby ->
                                text.getString(R.string.notif_medicine_title_for, reminder.name, baby)
                            } ?: text.getString(R.string.notif_medicine_title, reminder.name),
                        ).setContentText(text.getString(R.string.notif_medicine_text))
                        .addAction(
                            R.drawable.ic_stat_reminder,
                            text.getString(R.string.action_medicine_given),
                            QuickActionReceiver.medicineGiven(context, slot),
                        )
                    Notifications.post(context, Notifications.ID_MEDICINE_REMINDER + slot, builder)
                }
            }
        }

        private fun alarm(
            kind: ReminderKind,
            slot: Int = 0,
        ): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                // Bottle 0, sleep 1, medicines from MEDICINE_REQUEST on: one alarm each.
                if (kind == ReminderKind.MEDICINE) MEDICINE_REQUEST + slot else kind.ordinal,
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ReminderReceiver.ACTION)
                    .putExtra(ReminderReceiver.KIND, kind.name)
                    .putExtra(ReminderReceiver.SLOT, slot),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        private companion object {
            const val MEDICINE_REQUEST = 10
        }
    }
