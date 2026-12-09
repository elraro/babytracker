package eu.elraro.babytracker.surfaces

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import eu.elraro.babytracker.domain.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Runs [block] off the main thread and keeps the receiver alive until it ends. */
internal fun BroadcastReceiver.work(block: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
        try {
            block()
        } finally {
            pending.finish()
        }
    }
}

/** Buttons of the notification and the widget. Not exported: only this app's PendingIntents reach it. */
@AndroidEntryPoint
class QuickActionReceiver : BroadcastReceiver() {
    @Inject lateinit var actions: QuickActions

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (intent.action) {
            ACTION_WAKE -> work { actions.wake() }
            ACTION_TOGGLE_SLEEP -> work { actions.toggleSleep() }
            ACTION_MEDICINE_GIVEN -> work { actions.medicineGiven(intent.getIntExtra(SLOT, -1)) }
        }
    }

    companion object {
        const val ACTION_WAKE = "eu.elraro.babytracker.action.WAKE"
        const val ACTION_TOGGLE_SLEEP = "eu.elraro.babytracker.action.TOGGLE_SLEEP"
        const val ACTION_MEDICINE_GIVEN = "eu.elraro.babytracker.action.MEDICINE_GIVEN"
        private const val SLOT = "slot"
        private const val MEDICINE_REQUEST = 100

        /** "Given" on a medicine reminder: one PendingIntent per slot. */
        fun medicineGiven(
            context: Context,
            slot: Int,
        ): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                MEDICINE_REQUEST + slot,
                Intent(context, QuickActionReceiver::class.java).setAction(ACTION_MEDICINE_GIVEN).putExtra(SLOT, slot),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        fun intent(
            context: Context,
            action: String,
        ): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                action.hashCode(),
                Intent(context, QuickActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}

/** A reminder's alarm went off: shown only if it still applies (the other parent may have acted). */
@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var source: SurfaceSource

    @Inject lateinit var reminders: Reminders

    @Inject lateinit var time: TimeSource

    @Inject lateinit var surfaces: Surfaces

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION) return
        val kind = ReminderKind.entries.firstOrNull { it.name == intent.getStringExtra(KIND) } ?: return
        val slot = intent.getIntExtra(SLOT, 0)
        work {
            val state = source.snapshot()
            if (ReminderPlan.stillDue(kind, state, time.now(), time.zone(), slot)) reminders.show(kind, state, slot)
            // Nothing in Room changes at a reminder's time: plan again, so that tomorrow's dose has its alarm.
            surfaces.refreshNow()
        }
    }

    companion object {
        const val ACTION = "eu.elraro.babytracker.action.REMINDER"
        const val KIND = "kind"
        const val SLOT = "slot"
    }
}

/** Alarms do not survive a restart or an update: starting the app's process plans them again. */
@AndroidEntryPoint
class RestartReceiver : BroadcastReceiver() {
    @Inject lateinit var surfaces: Surfaces

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            work { surfaces.refreshNow() }
        }
    }
}
