package com.fieldos.core.auth

import kotlinx.coroutines.flow.StateFlow

data class AuthUser(val uid: String, val email: String?)

/** Platform-independent auth failures; the UI maps these to localized messages. */
enum class AuthError { InvalidCredentials, EmailAlreadyInUse, WeakPassword, InvalidEmail, UserDisabled, TooManyRequests, Network, Unknown }

class AuthException(val error: AuthError, message: String? = null, cause: Throwable? = null) : Exception(message ?: error.name, cause)

/**
 * Firebase Authentication behind one interface. Android uses the official Firebase SDK; web and
 * (for now) iOS use the Firebase Auth REST API. The backend only ever sees the ID token.
 */
interface AuthService {
    val currentUser: StateFlow<AuthUser?>

    suspend fun signIn(email: String, password: String): AuthUser

    suspend fun register(email: String, password: String): AuthUser

    suspend fun sendPasswordReset(email: String)

    /** Current Firebase ID token for the backend `Authorization: Bearer` header, refreshed when close to expiry. */
    suspend fun idToken(forceRefresh: Boolean = false): String?

    suspend fun signOut()
}
