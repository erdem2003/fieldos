package com.fieldos

import androidx.compose.ui.window.ComposeUIViewController
import com.fieldos.di.initKoin

private var koinStarted = false

fun MainViewController() = ComposeUIViewController(
    configure = {
        if (!koinStarted) {
            initKoin()
            koinStarted = true
        }
    },
) { App() }
