package com.fieldos.core.people

// Set-password links open in the browser (web app); the mobile apps never get one.
actual fun passwordSetupToken(): String? = null

actual fun leavePasswordSetup() = Unit
