package com.fieldos.core.location

import androidx.compose.runtime.Composable

/** Platform side of live location: the phone's GPS plus a background reporter (Android foreground service). */
interface LocationSharing {
    /** False on platforms that never share (web panel, iOS until implemented). */
    val supported: Boolean
    fun hasPermission(): Boolean
    /** Starts (or keeps) reporting a fix every [intervalSeconds] to the server. Idempotent. */
    fun start(intervalSeconds: Int)
    fun stop()
}

object NoLocationSharing : LocationSharing {
    override val supported = false
    override fun hasPermission() = false
    override fun start(intervalSeconds: Int) = Unit
    override fun stop() = Unit
}

/** Returns a function that shows the system permission prompt and reports whether it was granted. */
@Composable
expect fun rememberLocationPermissionRequest(onResult: (granted: Boolean) -> Unit): () -> Unit
