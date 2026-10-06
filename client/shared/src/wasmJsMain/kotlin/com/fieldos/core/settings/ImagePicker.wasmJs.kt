@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.fieldos.core.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Opens a file dialog and hands back "mime;base64data". */
@JsFun(
    """(done) => {
        const input = document.createElement('input');
        input.type = 'file';
        input.accept = 'image/jpeg,image/png';
        input.onchange = () => {
            const file = input.files && input.files[0];
            if (!file) return;
            const reader = new FileReader();
            reader.onload = () => {
                const url = String(reader.result);
                done(file.type + ';' + url.substring(url.indexOf(',') + 1));
            };
            reader.readAsDataURL(file);
        };
        input.click();
    }""",
)
private external fun jsPickImage(done: (String) -> Unit)

@OptIn(ExperimentalEncodingApi::class)
@Composable
actual fun rememberImagePicker(onPicked: (PickedImage) -> Unit): (() -> Unit)? {
    val callback = rememberUpdatedState(onPicked)
    return remember {
        {
            jsPickImage { result ->
                val sep = result.indexOf(';')
                if (sep > 0) callback.value(PickedImage(Base64.decode(result.substring(sep + 1)), result.substring(0, sep)))
            }
        }
    }
}
