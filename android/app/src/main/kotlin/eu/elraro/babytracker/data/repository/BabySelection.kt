package eu.elraro.babytracker.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.elraro.babytracker.domain.Baby
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Each baby's name by ID, or nothing for a single baby: names only matter to tell babies apart. */
fun namesWhenSeveral(babies: List<Baby>): Map<String, String> =
    if (babies.size > 1) babies.associate { it.id to it.name } else emptyMap()

/**
 * Which of the family's babies this phone is showing; per phone, not synced, so each parent
 * can look at a different baby. Everything that shows or records for "the baby" (screens,
 * widget, tile, notifications, reminders, report, export, import) follows it.
 */
@Singleton
class BabySelection(
    private val babies: BabyRepository,
    private val store: DataStore<Preferences>,
) {
    @Inject
    constructor(
        babies: BabyRepository,
        @ApplicationContext context: Context,
    ) : this(babies, PreferenceDataStoreFactory.create { context.preferencesDataStoreFile(FILE) })

    /** Every baby of the family, oldest first. */
    val all: Flow<List<Baby>> = babies.observeAll()

    /** The chosen baby; the oldest one when none was chosen or the chosen one is gone. */
    val baby: Flow<Baby?> =
        combine(all, store.data.map { it[SELECTED] }) { list, id ->
            list.firstOrNull { it.id == id }
                ?: list.firstOrNull()
        }.distinctUntilChanged()

    suspend fun current(): Baby? = baby.first()

    suspend fun select(id: String) {
        store.edit { it[SELECTED] = id }
    }

    private companion object {
        const val FILE = "baby_selection"
        val SELECTED = stringPreferencesKey("selected")
    }
}
