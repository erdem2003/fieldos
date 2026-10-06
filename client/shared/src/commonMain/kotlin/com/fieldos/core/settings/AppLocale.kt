package com.fieldos.core.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue

/**
 * In-app language override for Compose resources (JetBrains' documented pattern): each platform
 * makes `Locale.current` / string lookups follow [provides]' value; null = device language.
 */
expect object LocalAppLocale {
    val current: String @Composable get

    @Composable
    infix fun provides(value: String?): ProvidedValue<*>
}
