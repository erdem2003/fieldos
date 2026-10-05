package com.fieldos.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.fieldos.core.network.ApiException
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import fieldos.shared.generated.resources.Res
import fieldos.shared.generated.resources.loc_notification_body
import fieldos.shared.generated.resources.loc_notification_title
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.koin.android.ext.android.inject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

class AndroidLocationSharing(private val context: Context) : LocationSharing {
    override val supported = true

    override fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun start(intervalSeconds: Int) {
        if (!hasPermission()) return
        val intent = Intent(context, LocationSharingService::class.java).putExtra(LocationSharingService.EXTRA_INTERVAL, intervalSeconds)
        ContextCompat.startForegroundService(context, intent)
    }

    override fun stop() {
        context.stopService(Intent(context, LocationSharingService::class.java))
    }
}

@Composable
actual fun rememberLocationPermissionRequest(onResult: (granted: Boolean) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        onResult(result[Manifest.permission.ACCESS_FINE_LOCATION] == true || result[Manifest.permission.ACCESS_COARSE_LOCATION] == true)
    }
    return {
        val wanted = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            // The ongoing "sharing location" notification needs this on Android 13+.
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        launcher.launch(wanted.toTypedArray())
    }
}

/**
 * Reports the phone's position while the server's policy allows it (on shift, active job, not paused).
 * Runs as a location foreground service so it continues while the screen is off; a 409 from the server
 * (policy no longer allows sharing) stops it.
 */
class LocationSharingService : Service() {
    private val api: LocationApi by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var interval = 30

    private val callback = object : LocationCallback() {
        @OptIn(ExperimentalTime::class)
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            val fix = LocationFix(loc.latitude, loc.longitude, loc.accuracy.toDouble(), Clock.System.now().toString())
            scope.launch {
                runCatching { api.report(fix) }.onFailure { e -> if (e is ApiException.Conflict) stopSelf() }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission") // checked by AndroidLocationSharing.start and again below
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val wanted = intent?.getIntExtra(EXTRA_INTERVAL, 30) ?: 30
        val first = !running
        running = true
        if (first) {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        }
        if (first || wanted != interval) {
            interval = wanted
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) {
                stopSelf()
                return START_NOT_STICKY
            }
            client.removeLocationUpdates(callback)
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, interval * 1000L)
                .setMinUpdateIntervalMillis(interval * 1000L)
                .build()
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        }
        // Not sticky: after a process kill the app re-checks the policy before sharing again.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        client.removeLocationUpdates(callback)
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Konum paylaşımı", NotificationManager.IMPORTANCE_LOW))
        }
        val (title, body) = runBlocking { getString(Res.string.loc_notification_title) to getString(Res.string.loc_notification_body) }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            android.app.PendingIntent.getActivity(this, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        const val EXTRA_INTERVAL = "interval"
        private const val CHANNEL = "location_sharing"
        private const val NOTIFICATION_ID = 4101
        @Volatile private var running = false
    }
}
