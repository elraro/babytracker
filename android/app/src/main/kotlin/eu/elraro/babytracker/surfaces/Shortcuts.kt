package eu.elraro.babytracker.surfaces

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import eu.elraro.babytracker.MainActivity
import eu.elraro.babytracker.R

/**
 * Long-pressing the launcher icon offers Bottle, Diaper and Sleep. Published from code, not
 * from XML, because the target package differs between the release and staging builds; and
 * again on every start, so the labels follow the app's language.
 */
object Shortcuts {
    fun id(launch: QuickLaunch): String = launch.name.lowercase()

    fun publish(base: Context) {
        val text = AppText.context(base)
        val shortcuts =
            listOf(
                Triple(QuickLaunch.BOTTLE, R.string.action_add_bottle, R.drawable.ic_shortcut_bottle),
                Triple(QuickLaunch.DIAPER, R.string.action_add_diaper, R.drawable.ic_shortcut_diaper),
                Triple(QuickLaunch.SLEEP, R.string.shortcut_sleep, R.drawable.ic_shortcut_sleep),
            ).mapIndexed { rank, (launch, label, icon) ->
                ShortcutInfoCompat
                    .Builder(base, id(launch))
                    .setShortLabel(text.getString(label))
                    .setIcon(IconCompat.createWithResource(base, icon))
                    .setRank(rank)
                    .setIntent(Intent(base, MainActivity::class.java).setAction(launch.action))
                    .build()
            }
        ShortcutManagerCompat.setDynamicShortcuts(base, shortcuts)
    }
}
