@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.fieldos.core.people

@JsFun("() => { const p = window.location.pathname.split('/').filter(Boolean); return p.length === 2 && p[0] === 'sifre' && /^[A-Za-z0-9_-]{20,100}$/.test(p[1]) ? p[1] : null; }")
private external fun jsSetupToken(): String?

@JsFun("() => { window.history.replaceState(null, '', '/'); }")
private external fun jsLeaveSetup()

actual fun passwordSetupToken(): String? = jsSetupToken()

actual fun leavePasswordSetup() = jsLeaveSetup()
