package com.fieldos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.content.Intent
import com.fieldos.core.notifications.OpenRequests
import com.fieldos.core.notifications.PushChannels

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        PushChannels.ensure(this)
        handleOpen(intent)
        setContent { App() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpen(intent)
    }

    /** Notification tap (system-shown in background, ours in foreground): open its job or chat. */
    private fun handleOpen(intent: Intent?) {
        val extras = intent?.extras ?: return
        OpenRequests.fromPushData(extras.getString("conversationId"), extras.getString("workOrderId"))?.let(OpenRequests::open)
    }
}
