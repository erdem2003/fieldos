package com.fieldos.core.auth

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FirebaseRestAuthServiceTest {

    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private var now = 1_000_000L
    private val requests = mutableListOf<String>()
    private val bodies = mutableListOf<String>()

    private fun service(store: AuthSessionStore = InMemoryAuthSessionStore(), handler: (String) -> Pair<HttpStatusCode, String>) =
        FirebaseRestAuthService(
            apiKey = "test-key",
            store = store,
            httpClient = HttpClient(MockEngine { req ->
                val path = req.url.encodedPath
                requests += path
                bodies += (req.body as? io.ktor.http.content.TextContent)?.text.orEmpty()
                val (status, body) = handler(path)
                respond(body, status, json)
            }),
            nowMs = { now },
        )

    private val signInOk = HttpStatusCode.OK to
        """{"localId":"u1","email":"elif@a.test","idToken":"id-1","refreshToken":"rt-1","expiresIn":"3600"}"""

    @Test
    fun signInStoresSessionAndEmitsUser() = runTest {
        val store = InMemoryAuthSessionStore()
        val auth = service(store) { signInOk }
        val user = auth.signIn(" elif@a.test ", "secret")
        assertEquals(AuthUser("u1", "elif@a.test"), user)
        assertEquals(user, auth.currentUser.value)
        assertEquals("rt-1", store.load()?.refreshToken)
        assertTrue(requests.single().endsWith("accounts:signInWithPassword"))
        // Without this flag Firebase answers without tokens and sign-in fails (seen on web, 2026-10-05).
        assertTrue("\"returnSecureToken\":true" in bodies.single(), bodies.single())
    }

    @Test
    fun invalidCredentialsAreMapped() = runTest {
        val auth = service { HttpStatusCode.BadRequest to """{"error":{"code":400,"message":"INVALID_LOGIN_CREDENTIALS"}}""" }
        val e = assertFailsWith<AuthException> { auth.signIn("a@b.c", "x") }
        assertEquals(AuthError.InvalidCredentials, e.error)
        assertNull(auth.currentUser.value)
    }

    @Test
    fun weakPasswordAndDuplicateEmailAreMapped() {
        assertEquals(AuthError.WeakPassword, FirebaseRestAuthService.mapFirebaseError("WEAK_PASSWORD : Password should be at least 6 characters"))
        assertEquals(AuthError.EmailAlreadyInUse, FirebaseRestAuthService.mapFirebaseError("EMAIL_EXISTS"))
        assertEquals(AuthError.TooManyRequests, FirebaseRestAuthService.mapFirebaseError("TOO_MANY_ATTEMPTS_TRY_LATER"))
    }

    @Test
    fun freshTokenIsReusedWithoutNetwork() = runTest {
        val auth = service { signInOk }
        auth.signIn("elif@a.test", "secret")
        requests.clear()
        assertEquals("id-1", auth.idToken())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun tokenIsRefreshedNearExpiry() = runTest {
        val auth = service { path ->
            if (path.endsWith("/token")) HttpStatusCode.OK to """{"id_token":"id-2","refresh_token":"rt-2","expires_in":"3600","user_id":"u1"}"""
            else signInOk
        }
        auth.signIn("elif@a.test", "secret")
        now += 56 * 60 * 1000L // 4 minutes before expiry
        assertEquals("id-2", auth.idToken())
    }

    @Test
    fun revokedRefreshTokenSignsOut() = runTest {
        val auth = service { path ->
            if (path.endsWith("/token")) HttpStatusCode.BadRequest to """{"error":{"message":"TOKEN_EXPIRED"}}""" else signInOk
        }
        auth.signIn("elif@a.test", "secret")
        assertFailsWith<AuthException> { auth.idToken(forceRefresh = true) }
        assertNull(auth.currentUser.value)
    }

    @Test
    fun sessionIsRestoredFromStore() {
        val store = InMemoryAuthSessionStore().apply { save(AuthSession("u9", "x@y.z", "id", "rt", 0)) }
        assertEquals(AuthUser("u9", "x@y.z"), service(store) { signInOk }.currentUser.value)
    }
}
