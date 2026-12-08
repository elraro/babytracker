package eu.elraro.babytracker.data.local

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.elraro.babytracker.domain.GrowthReference
import javax.inject.Inject
import javax.inject.Singleton

/** The WHO growth standards shipped with the app; read once, on first use, off the main thread. */
@Singleton
class GrowthTables
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        val reference: GrowthReference by lazy {
            context.assets
                .open(FILE)
                .bufferedReader()
                .useLines(GrowthReference::parse)
        }

        private companion object {
            const val FILE = "who_growth_lms.csv"
        }
    }
