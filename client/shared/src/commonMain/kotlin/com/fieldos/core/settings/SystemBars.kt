package com.fieldos.core.settings

import androidx.compose.runtime.Composable

/** Keeps the status and navigation bar icons readable for the app theme chosen in Settings. No-op off Android. */
@Composable
expect fun SystemBarsTheme(dark: Boolean)
