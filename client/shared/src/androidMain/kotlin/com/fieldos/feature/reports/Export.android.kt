package com.fieldos.feature.reports

actual fun downloadText(fileName: String, content: String, mimeType: String) = Unit

actual fun printHtml(html: String) = Unit

actual val canExport: Boolean = false
