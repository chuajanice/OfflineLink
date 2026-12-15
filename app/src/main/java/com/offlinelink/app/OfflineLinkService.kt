package com.offlinelink.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class OfflineLinkApp : Application() {
    internal val model by lazy { OfflineLinkModel(this) }
}

class OfflineLinkBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || !context.canUseBluetooth()) return
        val model = (context.applicationContext as OfflineLinkApp).model
        if (model.state.value.automaticBluetooth && model.state.value.profile != null) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, OfflineLinkService::class.java)) }
        }
    }
}

class OfflineLinkService : Service() {
    private val model get() = (application as OfflineLinkApp).model
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var registered = false
    private var callMic = false
    private val overlay by lazy { OngoingCallOverlay(this) }
    private val setCallMic: (Boolean) -> Boolean = { enabled ->
        val previous = callMic
        callMic = enabled
        runCatching { foreground() }.isSuccess.also { if (!it) callMic = previous }
    }
    private val radioEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            model.setRadioOn(context.bluetoothRadioOn())
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == endCallAction) model.endCall()
        if (intent?.action == stopAction) model.setAutomaticBluetooth(false)
        val state = model.state.value
        if (!state.automaticBluetooth || state.profile == null || !canUseBluetooth()) {
            stopSelf()
            return START_NOT_STICKY
        }
        OfflineNotifications.createChannels(this)
        try {
            foreground()
            model.callMicrophone = setCallMic
            if (!registered) {
                ContextCompat.registerReceiver(this, radioEvents, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED)
                registered = true
            }
        } catch (_: Exception) {
            model.notice("Android could not start background connections. Check Nearby devices access and try again.")
            stopSelf()
            return START_NOT_STICKY
        }
        model.setBackgroundRunning(true)
        model.setRadioOn(bluetoothRadioOn())
        if (wakeLock == null) {
            val power = getSystemService(PowerManager::class.java)
            val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OfflineLink:bluetooth").apply { setReferenceCounted(false) }
            wakeLock = lock
            scope.launch {
                try {
                    model.state.map { state ->
                        ServicePresentation(
                            state.radioOn,
                            state.bluetoothActive && (state.bluetoothCount > 0 || state.hasPairedFriends),
                            state.liveCall?.takeIf { it.phase != LiveCallPhase.INCOMING },
                            state.activityVisible
                        )
                    }.distinctUntilChanged().collect { state ->
                        if (state.keepAwake && !lock.isHeld) lock.acquire()
                        if (!state.keepAwake && lock.isHeld) lock.release()
                        getSystemService(NotificationManager::class.java).notify(
                            serviceNotification, OfflineNotifications.service(this@OfflineLinkService, state.radioOn, state.call)
                        )
                        overlay.show(state.call?.takeUnless { state.appVisible })
                    }
                } finally {
                    if (lock.isHeld) lock.release()
                }
            }
        }
        return START_STICKY
    }

    private data class ServicePresentation(
        val radioOn: Boolean, val keepAwake: Boolean, val call: LiveCall?, val appVisible: Boolean
    )

    private fun foreground() {
        val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
            (if (callMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        val state = model.state.value
        val call = state.liveCall?.takeIf { it.phase != LiveCallPhase.INCOMING }
        ServiceCompat.startForeground(this, serviceNotification, OfflineNotifications.service(this, bluetoothRadioOn(), call), types)
    }

    override fun onDestroy() {
        if (model.callMicrophone === setCallMic) model.callMicrophone = null
        overlay.show(null)
        if (registered) unregisterReceiver(radioEvents)
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        model.setBackgroundRunning(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    internal companion object {
        const val stopAction = "com.offlinelink.app.STOP_CONNECTIONS"
        const val endCallAction = "com.offlinelink.app.END_CALL"
        private const val serviceNotification = 10
    }
}

internal fun Context.canUseBluetooth(): Boolean =
    checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
internal fun Context.bluetoothRadioOn(): Boolean = canUseBluetooth() && runCatching {
    getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
}.getOrDefault(false)

internal object OfflineNotifications {
    private const val links = "offlinelink_links"
    private const val events = "offlinelink_events"
    internal const val messages = "offlinelink_messages_v1"
    internal const val openCall = "com.offlinelink.app.OPEN_CALL"
    internal const val openPeer = "com.offlinelink.app.OPEN_PEER"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val soundName = context.resources.getResourceEntryName(R.raw.message_ting)
        val sound = Uri.parse("android.resource://${context.packageName}/raw/$soundName")
        val textAlerts = NotificationChannel(messages, "Incoming messages", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Offline text messages from friends"
            setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannels(listOf(
            NotificationChannel(links, "OfflineLink connection", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(events, "Voice alerts", NotificationManager.IMPORTANCE_DEFAULT),
            textAlerts
        ))
    }

    fun service(context: Context, radioOn: Boolean, call: LiveCall? = null): Notification {
        if (call != null) {
            val end = PendingIntent.getService(context, 3, Intent(context, OfflineLinkService::class.java)
                .setAction(OfflineLinkService.endCallAction), PendingIntent.FLAG_IMMUTABLE)
            val full = PendingIntent.getActivity(context, 4, callIntent(context), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(context, links)
                .setSmallIcon(R.drawable.offlinelink_notification)
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentTitle(call.peer.name)
                .setContentText(if (call.phase == LiveCallPhase.ACTIVE) "OfflineLink call in progress" else "Calling…")
                .setContentIntent(full)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(null, "End call", end).build())
                .build()
        }
        val stop = PendingIntent.getService(context, 1, Intent(context, OfflineLinkService::class.java)
            .setAction(OfflineLinkService.stopAction), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(context, links)
            .setSmallIcon(R.drawable.offlinelink_notification)
            .setContentTitle("OfflineLink")
            .setContentText(if (radioOn) "Listening for Bluetooth friends" else "Paused until Bluetooth is on")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .addAction(Notification.Action.Builder(null, "Pause", stop).build())
            .build()
    }

    fun message(context: Context, peer: Peer) {
        if (!alertsAllowed(context)) return
        val public = Notification.Builder(context, messages)
            .setSmallIcon(R.drawable.offlinelink_notification)
            .setContentTitle("OfflineLink")
            .setContentText("New message")
            .build()
        val notification = Notification.Builder(context, messages)
            .setSmallIcon(R.drawable.offlinelink_notification)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentTitle("New message from ${peer.name}")
            .setContentText("Tap to open the conversation")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setAutoCancel(true)
            .setContentIntent(openApp(context, peer.id))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(peer.id, 11, notification)
    }

    fun event(context: Context, id: Int, text: String) {
        if (!alertsAllowed(context)) return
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

    fun cancelEvent(context: Context, id: Int) {
        context.getSystemService(NotificationManager::class.java).cancel(id)
    }

    private fun alertsAllowed(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun callIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(openCall, true)

    private fun openApp(context: Context, peerId: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (peerId != null) {
            intent.data = Uri.Builder().scheme("offlinelink").authority("chat").appendPath(peerId).build()
            intent.putExtra(openPeer, peerId)
        }
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }
}
