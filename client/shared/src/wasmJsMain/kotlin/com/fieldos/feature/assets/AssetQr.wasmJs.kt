package com.fieldos.feature.assets

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@JsFun("(text) => window.fosQr ? window.fosQr.modules(text) : ''")
private external fun fosQrModules(text: String): String

@JsFun("(json) => window.fosQr && window.fosQr.print(json)")
private external fun fosQrPrint(labelsJson: String)

/** Uses fieldos-qr.js (qrcode-generator) loaded by index.html. */
actual fun qrModules(text: String): List<String>? = fosQrModules(text).takeIf { it.isNotEmpty() }?.split('\n')

actual fun printAssetLabels(labels: List<Pair<String, String>>) =
    fosQrPrint(Json.encodeToString(labels.map { (name, code) -> mapOf("name" to name, "code" to code, "payload" to assetQrPayload(code)) }))

actual val canPrintLabels: Boolean = true
