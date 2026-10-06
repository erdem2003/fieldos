package com.fieldos.feature.assets

/** Text encoded in an asset's QR label; the scanner and `/v1/assets/by-code` accept it. */
fun assetQrPayload(code: String): String = "fieldos:asset:$code"

/** QR modules as rows of '1' (dark) / '0', or null where the platform has no QR encoder (mobile). */
expect fun qrModules(text: String): List<String>?

/** Opens the browser print dialog with one QR label per asset (name, code). No-op on mobile. */
expect fun printAssetLabels(labels: List<Pair<String, String>>)

/** True where labels can be printed (web). */
expect val canPrintLabels: Boolean
