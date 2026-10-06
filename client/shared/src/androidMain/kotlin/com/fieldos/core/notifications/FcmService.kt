package com.fieldos.core.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.ntf_channel_critical
import fieldos.shared.generated.resources.ntf_channel_work
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.jetbrains.compose.resources.getString
import org.koin.android.ext.android.inject

class FcmPushTokens : PushTokens {
    override suspend fun token(): String? = runCatching { FirebaseMessaging.getInstance().token.await() }.getOrNull()
}

/** Channels the server's FCM messages target ("work", "work_critical"). */
object PushChannels {
    const val WORK = "work"
    const val CRITICAL = "work_critical"

    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val (work, critical) = runBlocking { getString(Res.string.ntf_channel_work) to getString(Res.string.ntf_channel_critical) }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(WORK, work, NotificationManager.IMPORTANCE_DEFAULT))
        manager.createNotificationChannel(NotificationChannel(CRITICAL, critical, NotificationManager.IMPORTANCE_HIGH))
    }
}

/**
 * Receives FCM messages. In the background Android shows the server's notification itself; in the
 * foreground we show it so a technician on the task screen still notices a new critical job.
 */
class FcmService : FirebaseMessagingService() {
    private val registration: PushRegistration by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        scope.launch { registration.register() }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val n = message.notification ?: return
        PushChannels.ensure(this)
        val channel = n.channelId ?: PushChannels.WORK
        val open = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            message.data["workOrderId"]?.let { putExtra("workOrderId", it) }
            message.data["conversationId"]?.let { putExtra("conversationId", it) }
        }?.let { PendingIntent.getActivity(this, message.messageId.hashCode(), it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(smallIcon())
            .setColor(BRAND)
            .setContentTitle(n.title)
            .setContentText(n.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(n.body))
            .setAutoCancel(true)
            .setPriority(if (channel == PushChannels.CRITICAL) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(message.messageId.hashCode(), notification) }
    }

    /** The app's FieldOS icon (androidApp resources, looked up by name from this library). */
    private fun smallIcon(): Int =
        resources.getIdentifier("ic_stat_fieldos", "drawable", packageName).takeIf { it != 0 } ?: android.R.drawable.ic_dialog_info

    private companion object {
        const val BRAND = 0xFF1D3B5C.toInt()
    }
}
