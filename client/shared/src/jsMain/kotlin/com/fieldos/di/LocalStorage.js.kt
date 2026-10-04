package com.fieldos.di

import kotlinx.browser.window

internal actual fun localStorageGet(key: String): String? = window.localStorage.getItem(key)
internal actual fun localStorageSet(key: String, value: String) = window.localStorage.setItem(key, value)
internal actual fun localStorageRemove(key: String) = window.localStorage.removeItem(key)
