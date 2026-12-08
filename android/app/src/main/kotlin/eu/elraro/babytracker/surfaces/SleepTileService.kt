package eu.elraro.babytracker.surfaces

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dagger.hilt.android.AndroidEntryPoint
import eu.elraro.babytracker.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** A Quick Settings tile: on while the baby sleeps; tapping it starts or ends the sleep. */
@AndroidEntryPoint
class SleepTileService : TileService() {
    @Inject lateinit var source: SurfaceSource

    @Inject lateinit var actions: QuickActions

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onStartListening() {
        super.onStartListening()
        scope.launch { show(source.snapshot()) }
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            actions.toggleSleep()
            show(source.snapshot())
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun show(state: SurfaceState) {
        val text = AppText.context(this)
        withContext(Dispatchers.Main) {
            val tile = qsTile ?: return@withContext
            tile.label = text.getString(R.string.tile_sleep)
            tile.state =
                when {
                    !state.ready -> Tile.STATE_UNAVAILABLE
                    state.openSleep != null -> Tile.STATE_ACTIVE
                    else -> Tile.STATE_INACTIVE
                }
            tile.updateTile()
        }
    }

    companion object {
        /** Asks the system to refresh the tile, if the user added it. */
        fun requestUpdate(context: Context) {
            requestListeningState(context, ComponentName(context, SleepTileService::class.java))
        }
    }
}
