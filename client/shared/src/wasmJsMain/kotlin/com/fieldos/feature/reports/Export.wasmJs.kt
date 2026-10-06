package com.fieldos.feature.reports

@JsFun(
    """(name, text, type) => {
        const url = URL.createObjectURL(new Blob([text], { type }));
        const a = document.createElement('a');
        a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }""",
)
private external fun jsDownload(name: String, text: String, type: String)

@JsFun("(html) => { const w = window.open('', '_blank'); if (!w) return; w.document.write(html); w.document.close(); w.focus(); setTimeout(() => w.print(), 300); }")
private external fun jsPrintHtml(html: String)

actual fun downloadText(fileName: String, content: String, mimeType: String) = jsDownload(fileName, content, mimeType)

actual fun printHtml(html: String) = jsPrintHtml(html)

actual val canExport: Boolean = true
