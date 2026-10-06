package com.fieldos.core.settings

import androidx.compose.runtime.Composable

@Composable
actual fun rememberImagePicker(onPicked: (PickedImage) -> Unit): (() -> Unit)? = null
