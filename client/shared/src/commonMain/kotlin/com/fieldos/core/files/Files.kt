package com.fieldos.core.files

import androidx.compose.runtime.Composable

/** A picked file: bytes, MIME type and the file's own name. */
class PickedFile(val bytes: ByteArray, val mimeType: String, val name: String)

/**
 * Returns a launcher for the platform file dialog limited to [mimeTypes] (e.g. image/jpeg,
 * application/pdf), or null where none exists yet (iOS).
 */
@Composable
expect fun rememberFilePicker(mimeTypes: List<String>, onPicked: (PickedFile) -> Unit): (() -> Unit)?

/** Saves [bytes] as a download (web). Elsewhere a no-op; see [canDownloadFiles]. */
expect fun downloadBytes(fileName: String, bytes: ByteArray, mimeType: String)

expect val canDownloadFiles: Boolean
