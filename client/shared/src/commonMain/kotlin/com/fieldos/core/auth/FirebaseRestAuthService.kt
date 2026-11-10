package com.fieldos.core.auth

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import kotlinx.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Firebase Authentication over its REST API (Identity Toolkit + Secure Token).
 * Used on web (Kotlin/Wasm, JS) and iOS until the native iOS SDK adapter exists.
 */
class FirebaseRestAuthService(
    private val apiKey: String,
    private val store: AuthSessionStore,
    httpClient: HttpClient,
    private val nowMs: () -> Long,
    /** host:port of the Firebase Auth emulator (local tests); null = Google's endpoints. */
    emulator: String? = null,
) : AuthService {

    private val identity = emulator?.let { "http://$it/identitytoolkit.googleapis.com/v1" } ?: IDENTITY
    private val secureToken = emulator?.let { "http://$it/securetoken.googleapis.com/v1" } ?: SECURE_TOKEN

    private val http = httpClient.config {
        install(ContentNegotiation) { json(AuthJson) }
        expectSuccess = false
    }
    private val refreshLock = Mutex()
    private val user = MutableStateFlow(store.load()?.let { AuthUser(it.uid, it.email) })
    override val currentUser: StateFlow<AuthUser?> = user.asStateFlow()

    override suspend fun signIn(email: String, password: String): AuthUser =
        authenticate("accounts:signInWithPassword", email, password)

    override suspend fun register(email: String, password: String): AuthUser =
        authenticate("accounts:signUp", email, password)

    override suspend fun sendPasswordReset(email: String) {
        val response = call {
            http.post("$identity/accounts:sendOobCode?key=$apiKey") {
                contentType(ContentType.Application.Json)
                setBody(OobRequest(requestType = "PASSWORD_RESET", email = email))
            }
        }
        response.ensureSuccess()
    }

    override suspend fun idToken(forceRefresh: Boolean): String? = refreshLock.withLock {
        val session = store.load() ?: return@withLock null
        if (!forceRefresh && session.expiresAtEpochMs - nowMs() > REFRESH_MARGIN_MS) return@withLock session.idToken
        val response = call {
            http.submitForm(
                url = "$secureToken/token?key=$apiKey",
                formParameters = parameters {
                    append("grant_type", "refresh_token")
                    append("refresh_token", session.refreshToken)
                },
            )
        }
        if (!response.status.isSuccess()) {
            // Refresh token revoked or user disabled: the session is no longer valid.
            store.clear()
            user.value = null
            response.ensureSuccess()
        }
        val body: RefreshResponse = response.body()
        val updated = session.copy(
            idToken = body.idToken,
            refreshToken = body.refreshToken,
            expiresAtEpochMs = nowMs() + body.expiresIn.toLong() * 1000,
        )
        store.save(updated)
        updated.idToken
    }

    override suspend fun signOut() {
        store.clear()
        user.value = null
    }

    private suspend fun authenticate(endpoint: String, email: String, password: String): AuthUser {
        val response = call {
            http.post("$identity/$endpoint?key=$apiKey") {
                contentType(ContentType.Application.Json)
                setBody(CredentialsRequest(email.trim(), password))
            }
        }
        response.ensureSuccess()
        val body: SignInResponse = response.body()
        store.save(
            AuthSession(
                uid = body.localId,
                email = body.email,
                idToken = body.idToken,
                refreshToken = body.refreshToken,
                expiresAtEpochMs = nowMs() + body.expiresIn.toLong() * 1000,
            ),
        )
        return AuthUser(body.localId, body.email).also { user.value = it }
    }

    private suspend fun call(block: suspend () -> HttpResponse): HttpResponse =
        try {
            block()
        } catch (e: IOException) {
            throw AuthException(AuthError.Network, cause = e)
        }

    private suspend fun HttpResponse.ensureSuccess() {
        if (status.isSuccess()) return
        val code = runCatching { AuthJson.decodeFromString<ErrorEnvelope>(bodyAsText()).error.message }.getOrNull().orEmpty()
        throw AuthException(mapFirebaseError(code), code)
    }

    companion object {
        private const val IDENTITY = "https://identitytoolkit.googleapis.com/v1"
        private const val SECURE_TOKEN = "https://securetoken.googleapis.com/v1"
        /** Refresh 5 minutes before the 1-hour ID token expires. */
        private const val REFRESH_MARGIN_MS = 5 * 60 * 1000L
        // encodeDefaults: request bodies rely on defaults such as returnSecureToken = true.
        private val AuthJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        internal fun mapFirebaseError(code: String): AuthError = when {
            code.startsWith("INVALID_LOGIN_CREDENTIALS") || code.startsWith("INVALID_PASSWORD") ||
                code.startsWith("EMAIL_NOT_FOUND") -> AuthError.InvalidCredentials
            code.startsWith("EMAIL_EXISTS") -> AuthError.EmailAlreadyInUse
            code.startsWith("WEAK_PASSWORD") -> AuthError.WeakPassword
            code.startsWith("INVALID_EMAIL") || code.startsWith("MISSING_EMAIL") -> AuthError.InvalidEmail
            code.startsWith("USER_DISABLED") -> AuthError.UserDisabled
            code.startsWith("TOO_MANY_ATTEMPTS") -> AuthError.TooManyRequests
            else -> AuthError.Unknown
        }
    }
}

@Serializable
private data class CredentialsRequest(val email: String, val password: String, val returnSecureToken: Boolean = true)

@Serializable
private data class OobRequest(val requestType: String, val email: String)

@Serializable
private data class SignInResponse(
    val localId: String,
    val email: String? = null,
    val idToken: String,
    val refreshToken: String,
    val expiresIn: String,
)

@Serializable
private data class RefreshResponse(
    @SerialName("id_token") val idToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: String,
)

@Serializable
private data class ErrorEnvelope(val error: ErrorBody)

@Serializable
private data class ErrorBody(val message: String = "")
