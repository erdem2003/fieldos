package com.fieldos.core.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class MemoryStore : KeyValueStore {
    val values = mutableMapOf<String, String>()
    override fun get(key: String) = values[key]
    override fun set(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}

class AppPreferencesTest {
    @Test
    fun themeAndLanguagePersistAndDefaultSensibly() {
        val store = MemoryStore()
        val prefs = AppPreferences(store)
        assertEquals(ThemeMode.Light, prefs.themeMode.value)
        assertNull(prefs.languageCode.value)
        prefs.setTheme(ThemeMode.Dark)
        prefs.setLanguage("en")
        val again = AppPreferences(store)
        assertEquals(ThemeMode.Dark, again.themeMode.value)
        assertEquals("en", again.languageCode.value)
        again.setLanguage(null)
        assertNull(AppPreferences(store).languageCode.value)
    }

    @Test
    fun initialsFallBackForPhotolessMembers() {
        assertEquals("OK", initialsOf("Onur Koç"))
        assertEquals("?", initialsOf("  "))
    }
}
