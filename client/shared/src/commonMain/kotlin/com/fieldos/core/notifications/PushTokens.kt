package com.fieldos.core.notifications

/** This device's push registration token (FCM on Android); null where push is not available. */
interface PushTokens {
    suspend fun token(): String?
}

object NoPushTokens : PushTokens {
    override suspend fun token(): String? = null
}

/** Registers this device for the signed-in user and unregisters it on sign-out. */
class PushRegistration(private val tokens: PushTokens, private val api: NotificationsApi) {
    suspend fun register() {
        tokens.token()?.let { runCatching { api.registerDevice(it) } }
    }

    suspend fun unregister() {
        tokens.token()?.let { runCatching { api.unregisterDevice(it) } }
    }
}
