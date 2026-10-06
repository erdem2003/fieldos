package com.fieldos.feature.assets

actual fun qrModules(text: String): List<String>? = null

actual fun printAssetLabels(labels: List<Pair<String, String>>) = Unit

actual val canPrintLabels: Boolean = false
