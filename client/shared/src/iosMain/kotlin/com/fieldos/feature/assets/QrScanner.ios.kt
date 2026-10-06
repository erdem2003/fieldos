package com.fieldos.feature.assets

import androidx.compose.runtime.Composable

@Composable
actual fun rememberQrScanner(onResult: (String?) -> Unit): (() -> Unit)? = null
