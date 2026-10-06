package com.fieldos.core.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { Light, Dark, System }

/** Small per-device key-value store (Android SharedPreferences, browser localStorage, iOS NSUserDefaults). */
interface KeyValueStore {
    fun get(key: String): String?
    fun set(key: String, value: String?)
}

/** Language and theme chosen in Settings (Figma: Ayarlar / Dil ve görünüm); kept on this device. */
class AppPreferences(private val store: KeyValueStore) {
    private val theme = MutableStateFlow(store.get(THEME)?.let { v -> ThemeMode.entries.firstOrNull { it.name == v } } ?: ThemeMode.Light)
    private val language = MutableStateFlow(store.get(LANGUAGE))

    val themeMode: StateFlow<ThemeMode> = theme.asStateFlow()

    /** "tr", "en" or null (device language). */
    val languageCode: StateFlow<String?> = language.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        store.set(THEME, mode.name)
        theme.value = mode
    }

    fun setLanguage(code: String?) {
        store.set(LANGUAGE, code)
        reopenShell = true
        reopenSection = true
        language.value = code
    }

    // A language change rebuilds the whole UI; these bring the user back to Settings instead of the start screen.
    private var reopenShell = false
    private var reopenSection = false

    /** True once after a language change: the shell should start on Settings. */
    fun takeReopenSettings(): Boolean = reopenShell.also { reopenShell = false }

    /** True once after a language change: Settings should show the language section. */
    fun takeReopenAppearance(): Boolean = reopenSection.also { reopenSection = false }

    private companion object {
        const val THEME = "fieldos.theme"
        const val LANGUAGE = "fieldos.language"
    }
}
