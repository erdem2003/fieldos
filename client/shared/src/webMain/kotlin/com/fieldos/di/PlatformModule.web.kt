package com.fieldos.di

import com.fieldos.core.auth.AuthService
import com.fieldos.core.auth.AuthSession
import com.fieldos.core.auth.AuthSessionStore
import com.fieldos.core.auth.FirebaseRestAuthService
import com.fieldos.core.config.ClientConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import kotlinx.serialization.json.Json
import com.fieldos.core.location.LocationSharing
import com.fieldos.core.location.NoLocationSharing
import org.koin.core.module.Module
import org.koin.dsl.module

internal expect fun localStorageGet(key: String): String?
internal expect fun localStorageSet(key: String, value: String)
internal expect fun localStorageRemove(key: String)

/**
 * Keeps the REST session in localStorage so a page reload stays signed in. Same trade-off as the
 * Firebase JS SDK: readable by scripts on this origin, so the CSP must forbid third-party scripts.
 */
private class BrowserAuthSessionStore : AuthSessionStore {
    private val key = "fieldos.auth.session"
    override fun load(): AuthSession? = localStorageGet(key)?.let { runCatching { Json.decodeFromString<AuthSession>(it) }.getOrNull() }
    override fun save(session: AuthSession) = localStorageSet(key, Json.encodeToString(session))
    override fun clear() = localStorageRemove(key)
}

actual fun platformModule(): Module = module {
    single<LocationSharing> { NoLocationSharing }
    single<com.fieldos.core.settings.KeyValueStore> { com.fieldos.core.settings.LocalStorageStore() }
    single<com.fieldos.core.notifications.PushTokens> { com.fieldos.core.notifications.NoPushTokens }
    single { HttpClient(Js) }
    single<AuthService> { FirebaseRestAuthService(ClientConfig.FIREBASE_WEB_API_KEY, BrowserAuthSessionStore(), get(), get(), emulator = ClientConfig.AUTH_EMULATOR.ifBlank { null }) }
}
