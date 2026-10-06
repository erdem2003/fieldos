package com.fieldos.core.settings

import androidx.compose.runtime.Composable

/** A picked image: bytes and MIME type (image/jpeg or image/png). */
class PickedImage(val bytes: ByteArray, val mimeType: String)

/** Returns a launcher for the platform photo picker, or null where none exists yet (iOS). */
@Composable
expect fun rememberImagePicker(onPicked: (PickedImage) -> Unit): (() -> Unit)?
