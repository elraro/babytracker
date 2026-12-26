package eu.elraro.babytracker.data

import eu.elraro.babytracker.TestBackend
import eu.elraro.babytracker.data.local.BabyEntity
import eu.elraro.babytracker.data.remote.ApiError
import eu.elraro.babytracker.data.remote.ApiResult
import eu.elraro.babytracker.data.repository.NewMember
import eu.elraro.babytracker.data.session.SessionState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AuthRepositoryTest {
    private val backend = TestBackend()
    private val auth = backend.auth
    private val baby = BabyEntity("baby-1", "Vera", "2026-07-01", null, null, 1, null)

    @After
    fun tearDown() = backend.close()

    @Test
    fun `login sends credentials and device and stores the session`() =
        runTest {
            backend.enqueueSession()

            val result = auth.login(backend.serverUrl, " a@example.com ", "secret-password")

            assertEquals(ApiResult.Ok(Unit), result)
            val request = backend.server.takeRequest()
            assertEquals("/api/v1/auth/login", request.url.encodedPath)
            assertNull(request.headers["Authorization"])
            val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
            assertEquals("a@example.com", body["email"]!!.jsonPrimitive.content)
            val device = body["device"]!!.jsonObject
            assertEquals(backend.session.deviceId(), device["id"]!!.jsonPrimitive.content)
            assertEquals("android", device["platform"]!!.jsonPrimitive.content)

            val state = auth.sessionState.first() as SessionState.SignedIn
            assertEquals("Casa", state.account.familyName)
            assertEquals(backend.serverUrl, state.account.serverUrl)
            assertEquals("access-1", backend.session.accessToken())
            assertEquals(1, backend.syncRequests)
        }

    @Test
    fun `server error codes are returned and nothing is stored`() =
        runTest {
            backend.enqueueError(401, "invalid_credentials")

            val result = auth.login(backend.serverUrl, "a@example.com", "wrong")

            assertEquals(ApiResult.Failure(ApiError.Server(401, "invalid_credentials")), result)
            assertEquals(SessionState.SignedOut(null), auth.sessionState.first())
        }

    @Test
    fun `an unreachable server is a network error`() =
        runTest {
            backend.server.close()
            assertEquals(ApiResult.Failure(ApiError.Network), auth.login(backend.serverUrl, "a@example.com", "x"))
        }

    @Test
    fun `a response that is not from our server is unexpected`() =
        runTest {
            backend.enqueueJson(502, "<html>Bad gateway</html>")
            assertEquals(ApiResult.Failure(ApiError.Unexpected), auth.login(backend.serverUrl, "a@example.com", "x"))
            backend.enqueueJson(200, "<html>Welcome to nginx</html>")
            assertEquals(ApiResult.Failure(ApiError.Unexpected), auth.login(backend.serverUrl, "a@example.com", "x"))
        }

    @Test
    fun `a setup code is redeemed without e-mail and an invitation with it`() =
        runTest {
            backend.enqueueSession()
            auth.redeemCode(backend.serverUrl, " K7QF-2M9X-PD4T ", "a-long-password", newMember = null)
            var body =
                Json
                    .parseToJsonElement(
                        backend.server
                            .takeRequest()
                            .body!!
                            .utf8(),
                    ).jsonObject
            assertEquals("K7QF-2M9X-PD4T", body["code"]!!.jsonPrimitive.content)
            assertFalse("email" in body)
            assertFalse("display_name" in body)

            backend.enqueueSession()
            auth.redeemCode(backend.serverUrl, "CODE", "a-long-password", NewMember("b@example.com", " Bea "))
            val request = backend.server.takeRequest()
            assertEquals("/api/v1/auth/invites/redeem", request.url.encodedPath)
            body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
            assertEquals("b@example.com", body["email"]!!.jsonPrimitive.content)
            assertEquals("Bea", body["display_name"]!!.jsonPrimitive.content)
        }

    @Test
    fun `logout clears session and local data even when the server cannot be reached`() =
        runTest {
            backend.enqueueSession()
            auth.login(backend.serverUrl, "a@example.com", "secret-password")
            backend.database.babyDao().upsert(baby)
            backend.server.close()
            val before = backend.exportsCleared

            auth.logout()

            assertEquals("the shared export is a copy of the records", before + 1, backend.exportsCleared)
            assertEquals(SessionState.SignedOut(null), auth.sessionState.first())
            assertTrue(
                backend.database
                    .babyDao()
                    .observeAll()
                    .first()
                    .isEmpty(),
            )
        }

    @Test
    fun `signing in again as the same family keeps local data`() =
        runTest {
            backend.enqueueSession()
            auth.login(backend.serverUrl, "a@example.com", "secret-password")
            backend.database.babyDao().upsert(baby)
            backend.session.expire()

            backend.enqueueSession(access = "access-2", refresh = "refresh-2")
            auth.login(backend.serverUrl, "a@example.com", "secret-password")

            assertEquals(
                listOf(baby),
                backend.database
                    .babyDao()
                    .observeAll()
                    .first(),
            )
        }

    @Test
    fun `signing in as another family removes the previous family's data`() =
        runTest {
            backend.enqueueSession()
            auth.login(backend.serverUrl, "a@example.com", "secret-password")
            backend.database.babyDao().upsert(baby)
            backend.session.expire()

            backend.enqueueSession(familyId = "family-2", email = "z@example.com")
            auth.login(backend.serverUrl, "z@example.com", "secret-password")

            assertTrue(
                backend.database
                    .babyDao()
                    .observeAll()
                    .first()
                    .isEmpty(),
            )
        }

    @Test
    fun `changing the password sends both and a wrong current one does not refresh the session`() =
        runTest {
            backend.signedIn()
            backend.enqueueJson(204, "")
            assertEquals(ApiResult.Ok(Unit), auth.changePassword("old-password", "new-password-1"))
            val request = backend.server.takeRequest()
            assertEquals("/api/v1/auth/password", request.url.encodedPath)
            assertEquals("Bearer access-1", request.headers["Authorization"])
            val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
            assertEquals("old-password", body["current_password"]!!.jsonPrimitive.content)
            assertEquals("new-password-1", body["new_password"]!!.jsonPrimitive.content)

            backend.enqueueError(401, "invalid_credentials")
            assertEquals(
                ApiResult.Failure(ApiError.Server(401, "invalid_credentials")),
                auth.changePassword("wrong", "new-password-1"),
            )
            // One request: the 401 was about the password, not the token, so no refresh followed.
            assertEquals(2, backend.server.requestCount)
            assertEquals("refresh-1", backend.session.refreshToken())
        }

    @Test
    fun `the device list names this phone and revoking it signs out and clears the data`() =
        runTest {
            backend.signedIn()
            backend.database.babyDao().upsert(baby)
            val me = backend.session.deviceId()
            backend.enqueueJson(
                200,
                """
                {"devices":[
                 {"id":"$me","user_id":"user-1","name":"Pixel","platform":"android","app_version":"1",
                  "created_at":"2026-10-01T10:00:00Z","last_seen_at":"2026-10-08T10:00:00Z","revoked_at":null},
                 {"id":"other","user_id":"user-2","name":"Old phone","platform":"android","app_version":"1",
                  "created_at":"2026-09-01T10:00:00Z","last_seen_at":"2026-09-08T10:00:00Z",
                  "revoked_at":"2026-09-09T10:00:00Z"}]}
                """.trimIndent(),
            )
            val devices = (auth.devices() as ApiResult.Ok).value
            assertEquals(me, devices.current)
            assertEquals(listOf(me, "other"), devices.devices.map { it.id })

            backend.enqueueJson(204, "")
            val cleared = backend.exportsCleared
            assertEquals(ApiResult.Ok(Unit), auth.revokeDevice("other"))
            assertTrue(auth.sessionState.first() is SessionState.SignedIn)
            assertEquals(cleared, backend.exportsCleared)
            backend.server.takeRequest() // the list
            assertEquals(
                "/api/v1/devices/other",
                backend.server
                    .takeRequest()
                    .url.encodedPath,
            )

            backend.enqueueJson(204, "")
            assertEquals(ApiResult.Ok(Unit), auth.revokeDevice(me))
            assertEquals(cleared + 1, backend.exportsCleared)
            assertTrue(auth.sessionState.first() is SessionState.SignedOut)
            assertTrue(
                backend.database
                    .babyDao()
                    .observeAll()
                    .first()
                    .isEmpty(),
            )
        }
}
