package com.fieldos.di

import com.fieldos.core.auth.AuthService
import com.fieldos.core.auth.FirebaseAndroidAuthService
import com.fieldos.core.config.ClientConfig
import com.fieldos.core.location.AndroidLocationSharing
import com.fieldos.core.notifications.FcmPushTokens
import com.fieldos.core.notifications.PushTokens
import com.fieldos.core.location.LocationSharing
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

actual fun platformModule(): Module = module {
    single {
        // Initialized from generated ClientConfig instead of google-services.json (no Gradle plugin needed).
        FirebaseApp.getApps(androidContext()).firstOrNull() ?: FirebaseApp.initializeApp(
            androidContext(),
            FirebaseOptions.Builder()
                .setProjectId(ClientConfig.FIREBASE_PROJECT_ID)
                .setApiKey(ClientConfig.FIREBASE_ANDROID_API_KEY)
                .setApplicationId(ClientConfig.FIREBASE_ANDROID_APP_ID)
                .setGcmSenderId(ClientConfig.FIREBASE_SENDER_ID)
                .build(),
        )
    }
    single<AuthService> {
        val auth = FirebaseAuth.getInstance(get<FirebaseApp>())
        // Local tests: the Auth emulator (reach the PC with `adb reverse tcp:9099 tcp:9099`).
        ClientConfig.AUTH_EMULATOR.takeIf { it.isNotBlank() }?.let { hp ->
            auth.useEmulator(hp.substringBefore(':'), hp.substringAfter(':').toInt())
        }
        FirebaseAndroidAuthService(auth)
    }
    // Slow mobile networks: OkHttp's 10 s read timeout cut off writes the server still completed.
    single {
        HttpClient(OkHttp) {
            engine {
                config {
                    connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
                    writeTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
                }
            }
        }
    }
    single<LocationSharing> { AndroidLocationSharing(androidContext()) }
    single<com.fieldos.core.settings.KeyValueStore> { com.fieldos.core.settings.SharedPreferencesStore(androidContext()) }
    single<PushTokens> { get<FirebaseApp>(); FcmPushTokens() }
}

/**
 * Firebase is configured in code (no google-services.json), so its automatic start-up fails. Call
 * from Application.onCreate after Koin so pushes and notification taps find it ready.
 */
fun startFirebase() {
    org.koin.core.context.GlobalContext.get().get<FirebaseApp>()
}
