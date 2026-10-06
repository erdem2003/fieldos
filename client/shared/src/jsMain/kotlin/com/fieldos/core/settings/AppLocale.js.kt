package com.fieldos.core.settings

internal actual fun setCustomLocale(value: String?) {
    js("window.__customLocale = value")
}
