package com.fieldos.feature.assets

import androidx.compose.runtime.Composable

/**
 * Starts the platform QR scanner; [onResult] gets the scanned text or null when cancelled.
 * Returns null where the platform has no scanner (web, iOS for now): only manual entry is offered.
 */
@Composable
expect fun rememberQrScanner(onResult: (String?) -> Unit): (() -> Unit)?
