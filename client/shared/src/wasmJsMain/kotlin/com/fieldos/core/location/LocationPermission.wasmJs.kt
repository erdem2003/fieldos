package com.fieldos.core.location

import androidx.compose.runtime.Composable

@Composable
actual fun rememberLocationPermissionRequest(onResult: (granted: Boolean) -> Unit): () -> Unit = { onResult(false) }
