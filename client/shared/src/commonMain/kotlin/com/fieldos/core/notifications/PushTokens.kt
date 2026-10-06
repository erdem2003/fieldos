package com.fieldos.core.notifications

/** This device's push registration token (FCM on Android); null where push is not available. */
interface PushTokens {
    suspend fun token(): String?
}

object NoPushTokens : PushTokens {
    override suspend fun token(): String? = null
}

/**
 * Registers this device for the signed-in user and unregisters it on sign-out. The app language goes
 * along (chosen in Settings, else the device's), so pushes arrive in it; registering again after a
 * language change updates it.
 */
class PushRegistration(
    private val tokens: PushTokens,
    private val api: NotificationsApi,
    private val language: () -> String? = { null },
) {
    suspend fun register() {
        tokens.token()?.let { runCatching { api.registerDevice(it, language()) } }
    }

    suspend fun unregister() {
        tokens.token()?.let { runCatching { api.unregisterDevice(it) } }
    }
}
