package com.fieldos.core.auth

import kotlinx.serialization.Serializable

/** Persisted REST auth session. The refresh token is the long-lived credential. */
@Serializable
data class AuthSession(
    val uid: String,
    val email: String?,
    val idToken: String,
    val refreshToken: String,
    val expiresAtEpochMs: Long,
)

interface AuthSessionStore {
    fun load(): AuthSession?
    fun save(session: AuthSession)
    fun clear()
}

/** Non-persistent store: the user signs in again after an app restart. */
class InMemoryAuthSessionStore : AuthSessionStore {
    private var session: AuthSession? = null
    override fun load() = session
    override fun save(session: AuthSession) { this.session = session }
    override fun clear() { session = null }
}
