package com.fieldos.di

import com.fieldos.core.auth.AuthService
import com.fieldos.core.auth.FirebaseRestAuthService
import com.fieldos.core.auth.InMemoryAuthSessionStore
import com.fieldos.core.config.ClientConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import com.fieldos.core.location.LocationSharing
import com.fieldos.core.location.NoLocationSharing
import org.koin.core.module.Module
import org.koin.dsl.module

// Interim iOS wiring until the native Firebase iOS SDK adapter and a Keychain-backed store exist.
// TODO(ios): needs an iOS Firebase app API key and Keychain session storage; built only on macOS.
actual fun platformModule(): Module = module {
    single<LocationSharing> { NoLocationSharing }
    single<com.fieldos.core.settings.KeyValueStore> { com.fieldos.core.settings.UserDefaultsStore() }
    single<com.fieldos.core.notifications.PushTokens> { com.fieldos.core.notifications.NoPushTokens }
    single { HttpClient(Darwin) }
    single<AuthService> { FirebaseRestAuthService(ClientConfig.FIREBASE_WEB_API_KEY, InMemoryAuthSessionStore(), get(), get(), emulator = ClientConfig.AUTH_EMULATOR.ifBlank { null }) }
}
