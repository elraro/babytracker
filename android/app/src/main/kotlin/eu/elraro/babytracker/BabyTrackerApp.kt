package eu.elraro.babytracker

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import eu.elraro.babytracker.surfaces.Surfaces
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Inject

@HiltAndroidApp
class BabyTrackerApp : Application() {
    @Inject lateinit var surfaces: Surfaces

    /** Lives as long as the process: what is shown outside the app follows the records. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        surfaces.start(scope)
    }
}
