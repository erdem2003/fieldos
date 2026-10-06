@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.fieldos.core.settings

@JsFun("(v) => { window.__customLocale = v; }")
private external fun jsSetLocale(value: String?)

internal actual fun setCustomLocale(value: String?) = jsSetLocale(value)
