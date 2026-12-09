package eu.elraro.babytracker.data.update

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.elraro.babytracker.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Version names like "1.2.3", with an optional leading "v" and fewer parts allowed. */
object Versions {
    private val PATTERN = Regex("""^v?(\d{1,6})(?:\.(\d{1,6}))?(?:\.(\d{1,6}))?$""")

    fun parse(version: String): List<Int>? =
        PATTERN
            .matchEntire(version.trim())
            ?.groupValues
            ?.drop(1)
            ?.map { it.toIntOrNull() ?: 0 }

    /** Whether [candidate] is a later version than [installed]; false if either is not a version. */
    fun newer(
        candidate: String,
        installed: String,
    ): Boolean {
        val a = parse(candidate) ?: return false
        val b = parse(installed) ?: return false
        return a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x > y } ?: false
    }
}

data class UpdateState(
    /** Off until the user turns it on: the check contacts GitHub. */
    val enabled: Boolean = false,
    /** The latest published release seen, as its tag ("v1.2.3"). */
    val latest: String? = null,
    /** The release already announced in a notification. */
    val notified: String? = null,
)

/** This phone's update-check choice and what it found; not synced. */
@Singleton
class UpdateStore(
    private val store: DataStore<Preferences>,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(PreferenceDataStoreFactory.create { context.preferencesDataStoreFile(FILE) })

    val state: Flow<UpdateState> =
        store.data.map { UpdateState(it[ENABLED] ?: false, it[LATEST], it[NOTIFIED]) }

    suspend fun setEnabled(on: Boolean) {
        store.edit { it[ENABLED] = on }
    }

    suspend fun setLatest(tag: String) {
        store.edit { it[LATEST] = tag }
    }

    suspend fun setNotified(tag: String) {
        store.edit { it[NOTIFIED] = tag }
    }

    private companion object {
        const val FILE = "updates"
        val ENABLED = booleanPreferencesKey("enabled")
        val LATEST = stringPreferencesKey("latest")
        val NOTIFIED = stringPreferencesKey("notified")
    }
}

/**
 * Asks GitHub which release of this app is the latest. The request carries no account,
 * token or record: GitHub sees the phone's address and a generic User-Agent, nothing else.
 * Its own client: the app's clients point at the family's server and add its token.
 */
@Singleton
class UpdateChecker(
    private val client: OkHttpClient,
    private val latestUrl: HttpUrl,
    private val store: UpdateStore,
    private val installed: String,
) {
    @Inject
    constructor(store: UpdateStore) : this(
        OkHttpClient
            .Builder()
            .connectTimeout(TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_S, TimeUnit.SECONDS)
            .build(),
        "https://api.github.com/repos/${BuildConfig.UPDATE_REPOSITORY}/releases/latest".toHttpUrl(),
        store,
        BuildConfig.VERSION_NAME,
    )

    /**
     * [NO_RELEASE]: GitHub answered, but there is no usable release (none published yet, or not a
     * version): asking again soon would not change that. [FAILED]: unreachable or a server error,
     * worth one more try.
     */
    enum class Outcome { UP_TO_DATE, NEWER, NO_RELEASE, FAILED }

    suspend fun check(): Outcome {
        val tag =
            when (val latest = latestTag()) {
                Latest.Unreachable -> return Outcome.FAILED
                Latest.None -> return Outcome.NO_RELEASE
                is Latest.Tag -> latest.tag
            }
        store.setLatest(tag)
        return if (Versions.newer(tag, installed)) Outcome.NEWER else Outcome.UP_TO_DATE
    }

    private sealed interface Latest {
        data class Tag(
            val tag: String,
        ) : Latest

        data object None : Latest

        data object Unreachable : Latest
    }

    private suspend fun latestTag(): Latest =
        withContext(Dispatchers.IO) {
            val request =
                Request
                    .Builder()
                    .url(latestUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "BabyTracker-Android")
                    .build()
            try {
                client.newCall(request).execute().use { response ->
                    if (response.code >= SERVER_ERROR) return@withContext Latest.Unreachable
                    if (!response.isSuccessful) return@withContext Latest.None
                    val tag =
                        runCatching {
                            Json
                                .parseToJsonElement(response.body.string())
                                .jsonObject["tag_name"]
                                ?.jsonPrimitive
                                ?.contentOrNull
                        }.getOrNull()
                    // Only a version-shaped tag is kept: it ends up in a link and on screen.
                    tag?.takeIf { Versions.parse(it) != null }?.let(Latest::Tag) ?: Latest.None
                }
            } catch (_: IOException) {
                Latest.Unreachable
            }
        }

    companion object {
        private const val TIMEOUT_S = 20L
        private const val SERVER_ERROR = 500

        /** The release page; built here, never taken from the response. */
        fun releasePage(tag: String): String = "https://github.com/${BuildConfig.UPDATE_REPOSITORY}/releases/tag/$tag"
    }
}
