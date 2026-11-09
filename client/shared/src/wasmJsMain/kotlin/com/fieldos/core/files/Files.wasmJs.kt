@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.fieldos.core.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Opens a file dialog and hands back "mime;name;base64data" (the name has ';' removed). */
@JsFun(
    """(accept, done) => {
        const input = document.createElement('input');
        input.type = 'file';
        input.accept = accept;
        input.onchange = () => {
            const file = input.files && input.files[0];
            if (!file) return;
            const reader = new FileReader();
            reader.onload = () => {
                const url = String(reader.result);
                done(file.type + ';' + file.name.replace(/;/g, ' ') + ';' + url.substring(url.indexOf(',') + 1));
            };
            reader.readAsDataURL(file);
        };
        input.click();
    }""",
)
private external fun jsPickFile(accept: String, done: (String) -> Unit)

@JsFun(
    """(name, base64, type) => {
        const raw = atob(base64);
        const bytes = new Uint8Array(raw.length);
        for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
        const url = URL.createObjectURL(new Blob([bytes], { type }));
        const a = document.createElement('a');
        a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }""",
)
private external fun jsDownloadBase64(name: String, base64: String, type: String)

@OptIn(ExperimentalEncodingApi::class)
@Composable
actual fun rememberFilePicker(mimeTypes: List<String>, onPicked: (PickedFile) -> Unit): (() -> Unit)? {
    val callback = rememberUpdatedState(onPicked)
    val accept = mimeTypes.joinToString(",")
    return remember(accept) {
        {
            jsPickFile(accept) { result ->
                val a = result.indexOf(';')
                val b = result.indexOf(';', a + 1)
                if (a > 0 && b > a) callback.value(PickedFile(Base64.decode(result.substring(b + 1)), result.substring(0, a), result.substring(a + 1, b)))
            }
        }
    }
}

@OptIn(ExperimentalEncodingApi::class)
actual fun downloadBytes(fileName: String, bytes: ByteArray, mimeType: String) =
    jsDownloadBase64(fileName, Base64.encode(bytes), mimeType)

actual val canDownloadFiles: Boolean = true
