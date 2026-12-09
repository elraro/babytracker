package eu.elraro.babytracker.data.update

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class UpdateCheckerTest {
    private val server = MockWebServer()
    private val dir: File = Files.createTempDirectory("updates").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = UpdateStore(PreferenceDataStoreFactory.create(scope = scope) { File(dir, "u.preferences_pb") })
    private lateinit var checker: UpdateChecker

    @Before
    fun setUp() {
        server.start()
        checker = UpdateChecker(OkHttpClient(), server.url("/repos/o/r/releases/latest"), store, "1.2.0")
    }

    @After
    fun tearDown() {
        server.close()
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun reply(
        body: String,
        code: Int = 200,
    ) = server.enqueue(
        MockResponse
            .Builder()
            .code(code)
            .body(body)
            .build(),
    )

    @Test
    fun `versions compare part by part, with or without v`() {
        assertTrue(Versions.newer("v1.10.0", "1.9.9"))
        assertTrue(Versions.newer("2", "1.9"))
        assertFalse(Versions.newer("v1.2.0", "1.2.0"))
        assertFalse(Versions.newer("1.2", "1.2.0"))
        assertFalse(Versions.newer("v1.1.9", "1.2.0"))
        assertFalse(Versions.newer("latest", "1.2.0"))
        assertNull(Versions.parse("v1.2.3-beta"))
    }

    @Test
    fun `a newer release is found and stored, and the request carries nothing personal`() =
        runBlocking {
            reply("""{"tag_name":"v1.3.0","html_url":"https://evil.example/x","name":"x"}""")
            assertEquals(UpdateChecker.Outcome.NEWER, checker.check())
            assertEquals("v1.3.0", store.state.first().latest)
            val request = server.takeRequest()
            assertEquals("/repos/o/r/releases/latest", request.url.encodedPath)
            assertNull(request.headers["Authorization"])
            assertNull(request.headers["Cookie"])
            assertEquals("BabyTracker-Android", request.headers["User-Agent"])
            // The link is built from the tag, never taken from the response.
            assertTrue(UpdateChecker.releasePage("v1.3.0").startsWith("https://github.com/"))
        }

    @Test
    fun `the same version is up to date`() =
        runBlocking {
            reply("""{"tag_name":"v1.2.0"}""")
            assertEquals(UpdateChecker.Outcome.UP_TO_DATE, checker.check())
        }

    @Test
    fun `errors, garbage and odd tags fail without storing anything`() =
        runBlocking {
            // No release yet, or nothing usable: not worth retrying before the next daily run.
            reply("", code = 404)
            assertEquals(UpdateChecker.Outcome.NO_RELEASE, checker.check())
            reply("not json")
            assertEquals(UpdateChecker.Outcome.NO_RELEASE, checker.check())
            reply("""{"tag_name":"<script>"}""")
            assertEquals(UpdateChecker.Outcome.NO_RELEASE, checker.check())
            // A server error or no connection is worth one more try.
            reply("", code = 503)
            assertEquals(UpdateChecker.Outcome.FAILED, checker.check())
            server.close()
            assertEquals(UpdateChecker.Outcome.FAILED, checker.check())
            assertNull(store.state.first().latest)
            assertFalse(store.state.first().enabled)
        }
}
