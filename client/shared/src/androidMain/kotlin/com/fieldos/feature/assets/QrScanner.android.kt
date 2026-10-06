package com.fieldos.feature.assets

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Google code scanner (Play services): its own camera screen, so the app needs no camera
 * permission and downloads the scanner module on first use.
 */
@Composable
actual fun rememberQrScanner(onResult: (String?) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val callback = rememberUpdatedState(onResult)
    return remember(context) {
        val scanner = GmsBarcodeScanning.getClient(context)
        val start: () -> Unit = {
            scanner.startScan()
                .addOnSuccessListener { barcode -> callback.value(barcode.rawValue) }
                .addOnCanceledListener { callback.value(null) }
                .addOnFailureListener { callback.value(null) }
        }
        start
    }
}
