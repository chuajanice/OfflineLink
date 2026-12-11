package com.offlinelink.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class OfflineLinkApp : Application() {
    internal val model by lazy { OfflineLinkModel(this) }
}

class OfflineLinkService : Service() {
    private val model get() = (application as OfflineLinkApp).model
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == stopAction) {
            stopSelf()
            return START_NOT_STICKY
        }
        OfflineNotifications.createChannels(this)
        try {
            ServiceCompat.startForeground(this, 10, OfflineNotifications.service(this),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (_: Exception) {
            model.notice("Android could not start offline communication. Check nearby device permissions and try again.")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!model.state.value.bluetoothActive) {
            model.startBluetooth()
            if (!model.state.value.bluetoothActive) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (wakeLock == null) {
            val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OfflineLink:active-direct-links").apply {
                setReferenceCounted(false)
            }
            wakeLock = lock
            scope.launch {
                model.state.collect { state ->
                    // Screen-off delivery needs the CPU only while the user has an active link.
                    if (!state.bluetoothActive) {
                        stopSelf()
                        return@collect
                    }
                    val keepAwake = state.bluetoothCount > 0
                    if (keepAwake && !lock.isHeld) lock.acquire()
                    if (!keepAwake && lock.isHeld) lock.release()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        model.stopBluetooth()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    internal companion object {
        const val stopAction = "com.offlinelink.app.STOP_CONNECTIONS"
    }
}

internal object OfflineNotifications {
    private const val links = "offlinelink_links"
    private const val events = "offlinelink_events"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(listOf(
            NotificationChannel(links, "OfflineLink connection", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(events, "Messages and voice", NotificationManager.IMPORTANCE_DEFAULT)
        ))
    }

    fun service(context: Context): Notification {
        val stop = PendingIntent.getService(context, 1, Intent(context, OfflineLinkService::class.java)
            .setAction(OfflineLinkService.stopAction), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(context, links)
            .setSmallIcon(R.drawable.offlinelink_notification)
            .setContentTitle("OfflineLink is active")
            .setContentText("Waiting for or maintaining Bluetooth connections")
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    fun event(context: Context, id: Int, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val notification = Notification.Builder(context, events)
            .setSmallIcon(R.drawable.offlinelink_notification)
            .setContentTitle("OfflineLink")
            .setContentText(text)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(id, notification)
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE)
}
