package com.fieldos.feature.reports

/** Saves [rows] as a CSV file Excel opens directly (UTF-8 with BOM, semicolon separated). */
fun csvOf(rows: List<List<String>>): String =
    "﻿" + rows.joinToString("\r\n") { row -> row.joinToString(";") { cell -> "\"" + cell.replace("\"", "\"\"") + "\"" } }

/** Browser download of a text file; no-op where there is no browser. */
expect fun downloadText(fileName: String, content: String, mimeType: String = "text/csv;charset=utf-8")

/** Opens [html] (a full document) in a new window with the print dialog (print or save as PDF). */
expect fun printHtml(html: String)

/** True on web, where download and print exist. */
expect val canExport: Boolean
