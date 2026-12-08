package eu.elraro.babytracker.surfaces

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.elraro.babytracker.MainActivity
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.DiaperKind
import eu.elraro.babytracker.domain.TimeSource
import eu.elraro.babytracker.stats.NextSleep
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Draws the home-screen widget from [SurfaceState]. */
@Singleton
class WidgetUpdater
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val time: TimeSource,
    ) {
        fun update(state: SurfaceState) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, BabyWidgetProvider::class.java))
            if (ids.isEmpty()) return
            manager.updateAppWidget(ids, views(state))
        }

        fun views(state: SurfaceState): RemoteViews {
            val text = AppText.context(context)
            val views = RemoteViews(context.packageName, R.layout.widget_baby)
            views.setOnClickPendingIntent(R.id.widget_root, Notifications.openApp(context))
            if (!state.ready) {
                views.setTextViewText(R.id.widget_bottle, text.getString(R.string.widget_open_app))
                listOf(R.id.widget_diaper, R.id.widget_sleep, R.id.widget_next, R.id.widget_buttons)
                    .forEach { views.setViewVisibility(it, View.GONE) }
                return views
            }
            showRecords(views, state, text)
            views.setTextViewText(
                R.id.widget_action_sleep,
                text.getString(if (state.openSleep != null) R.string.action_wake else R.string.action_sleep),
            )
            views.setOnClickPendingIntent(R.id.widget_action_bottle, openOn(QuickLaunch.BOTTLE))
            views.setOnClickPendingIntent(R.id.widget_action_diaper, openOn(QuickLaunch.DIAPER))
            views.setOnClickPendingIntent(
                R.id.widget_action_sleep,
                QuickActionReceiver.intent(context, QuickActionReceiver.ACTION_TOGGLE_SLEEP),
            )
            return views
        }

        /** The four lines: last bottle, last diaper, sleep or awake, and the estimate. */
        private fun showRecords(
            views: RemoteViews,
            state: SurfaceState,
            text: Context,
        ) {
            val formatters = AppText.formatters(text, time.zone())
            val today = time.now().atZone(time.zone()).toLocalDate()
            val at = { instant: Instant -> formatters.timeOn(instant, today) }
            val bottle = state.lastBottle
            views.setTextViewText(
                R.id.widget_bottle,
                if (bottle == null) {
                    text.getString(R.string.card_no_feed)
                } else {
                    text.getString(R.string.widget_bottle, at(bottle.startedAt), bottle.amountMl ?: 0)
                },
            )
            val diaper = state.lastDiaper
            views.setTextViewText(
                R.id.widget_diaper,
                if (diaper == null) {
                    text.getString(R.string.card_no_diaper)
                } else {
                    text.getString(
                        R.string.widget_diaper,
                        at(diaper.startedAt),
                        text.getString(diaperLabel(diaper.diaperKind)),
                    )
                },
            )
            val open = state.openSleep
            val last = state.lastSleep
            views.setTextViewText(
                R.id.widget_sleep,
                when {
                    open != null -> text.getString(R.string.sleep_sleeping_since, at(open.startedAt))
                    last?.endedAt != null -> text.getString(R.string.sleep_awake_since, at(last.endedAt))
                    else -> text.getString(R.string.card_no_sleep)
                },
            )
            val next = state.nextSleep?.takeIf { open == null && it.status == NextSleep.STATUS_OK }
            val start = next?.windowStart?.let(Instant::parse)
            val end = next?.windowEnd?.let(Instant::parse)
            if (start != null && end != null) {
                views.setTextViewText(
                    R.id.widget_next,
                    text.getString(R.string.widget_next, at(start), formatters.time(end)),
                )
                views.setViewVisibility(R.id.widget_next, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_next, View.GONE)
            }
        }

        private fun diaperLabel(kind: DiaperKind?): Int =
            when (kind) {
                DiaperKind.DIRTY -> R.string.diaper_dirty
                DiaperKind.BOTH -> R.string.diaper_both
                else -> R.string.diaper_wet
            }

        /** Opens the app with the bottle or diaper choices on screen: an amount or a kind is needed. */
        private fun openOn(launch: QuickLaunch): PendingIntent =
            PendingIntent.getActivity(
                context,
                launch.ordinal,
                Intent(context, MainActivity::class.java)
                    .setAction(launch.action)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }

@AndroidEntryPoint
class BabyWidgetProvider : AppWidgetProvider() {
    @Inject lateinit var surfaces: Surfaces

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        work { surfaces.refreshNow() }
    }
}
