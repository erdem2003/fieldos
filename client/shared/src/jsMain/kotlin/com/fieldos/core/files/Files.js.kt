package com.fieldos.core.files

import androidx.compose.runtime.Composable

@Composable
actual fun rememberFilePicker(mimeTypes: List<String>, onPicked: (PickedFile) -> Unit): (() -> Unit)? = null

actual fun downloadBytes(fileName: String, bytes: ByteArray, mimeType: String) = Unit

actual val canDownloadFiles: Boolean = false
