package com.fieldos.core.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.intl.Locale

actual object LocalAppLocale {
    private val LocalLocale = staticCompositionLocalOf { Locale.current }

    actual val current: String
        @Composable get() = LocalLocale.current.toString()

    /** index.html makes navigator.languages return window.__customLocale when set. */
    @Composable
    actual infix fun provides(value: String?): ProvidedValue<*> {
        setCustomLocale(value?.replace('_', '-'))
        return LocalLocale.provides(Locale.current)
    }
}

internal expect fun setCustomLocale(value: String?)
