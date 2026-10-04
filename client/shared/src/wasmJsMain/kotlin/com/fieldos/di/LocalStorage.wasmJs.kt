@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.fieldos.di

@JsFun("(key) => window.localStorage.getItem(key)")
private external fun lsGet(key: String): String?

@JsFun("(key, value) => window.localStorage.setItem(key, value)")
private external fun lsSet(key: String, value: String)

@JsFun("(key) => window.localStorage.removeItem(key)")
private external fun lsRemove(key: String)

internal actual fun localStorageGet(key: String): String? = lsGet(key)
internal actual fun localStorageSet(key: String, value: String) = lsSet(key, value)
internal actual fun localStorageRemove(key: String) = lsRemove(key)
