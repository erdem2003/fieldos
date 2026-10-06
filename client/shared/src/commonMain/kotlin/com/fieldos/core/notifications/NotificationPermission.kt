package com.fieldos.core.notifications

import androidx.compose.runtime.Composable

/**
 * Asks once per app start for permission to show notifications where the platform requires it
 * (Android 13+); without it pushes arrive but are never shown. No-op elsewhere.
 */
@Composable
expect fun RequestNotificationPermission()
