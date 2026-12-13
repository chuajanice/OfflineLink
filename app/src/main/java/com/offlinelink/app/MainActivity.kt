package com.offlinelink.app

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private lateinit var model: OfflineLinkModel
    private var microphoneAllowed by mutableStateOf(false)
    private var notificationsAllowed by mutableStateOf(false)
    private val nearbyPermissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) enableCommunication()
        else model.notice("Allow Nearby devices access to use Bluetooth.")
    }
    private val microphonePermissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        microphoneAllowed = granted
        if (!granted) model.notice("Allow microphone access in Android Settings to use push-to-talk.")
    }
    private val notificationPermissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsAllowed = granted
        if (!granted) model.notice("Lock-screen alerts are off. You can enable them in Android Settings.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model = (application as OfflineLinkApp).model
        setContent {
            val state by model.state.collectAsState()
            LaunchedEffect(state.profile?.id) { resumeCommunication() }
            OfflineLinkTheme {
                LinkScreen(state, model, microphoneAllowed, notificationsAllowed,
                    startBluetooth = {
                        if (canUseBluetooth()) enableCommunication()
                        else nearbyPermissions.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    },
                    stopBluetooth = {
                        model.setAutomaticBluetooth(false)
                        stopService(Intent(this, OfflineLinkService::class.java))
                    },
                    requestMic = { microphonePermissions.launch(Manifest.permission.RECORD_AUDIO) },
                    openBluetooth = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                    requestAlerts = {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            notificationPermissions.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            OfflineNotifications.createChannels(this)
                            startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                                .putExtra(Settings.EXTRA_CHANNEL_ID, OfflineNotifications.messages))
                        }
                    }
                )
            }
        }
        openNotification(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openNotification(intent)
    }

    private fun openNotification(intent: Intent) {
        intent.getStringExtra(OfflineNotifications.openPeer)?.let { id ->
            if (model.state.value.contacts.any { it.peer.id == id }) model.viewConversation(id)
            intent.removeExtra(OfflineNotifications.openPeer)
        }
    }

    override fun onResume() {
        super.onResume()
        model.setActivityVisible(true)
        microphoneAllowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        notificationsAllowed = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        model.setRadioOn(bluetoothRadioOn())
        resumeCommunication()
    }

    override fun onPause() {
        model.setActivityVisible(false)
        super.onPause()
    }

    private fun enableCommunication() {
        model.setAutomaticBluetooth(true)
        resumeCommunication()
    }

    private fun resumeCommunication() {
        val state = model.state.value
        if (state.profile == null || !state.automaticBluetooth || state.backgroundRunning || !canUseBluetooth()) return
        try {
            ContextCompat.startForegroundService(this, Intent(this, OfflineLinkService::class.java))
        } catch (_: Exception) {
            model.notice("Android could not start offline communication. Reopen the app and try again.")
        }
    }


}

private val palette = lightColorScheme(
    primary = Color(0xFF155344),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5EEE2),
    onPrimaryContainer = Color(0xFF123D32),
    secondary = Color(0xFF435D54),
    surface = Color(0xFFF5F7F3),
    onSurface = Color(0xFF172923),
    surfaceVariant = Color(0xFFE7EEE8),
    outlineVariant = Color(0xFFD0DBD1),
    error = Color(0xFF992F32)
)

@Composable
private fun OfflineLinkTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = palette, content = content)

private enum class DetailPage { REQUESTS, CALL_HISTORY, WALKIE_TALKIE, WALKIE_HISTORY }

@Composable
private fun LinkScreen(
    state: LinkUi, model: OfflineLinkModel, microphoneAllowed: Boolean, notificationsAllowed: Boolean,
    startBluetooth: () -> Unit, stopBluetooth: () -> Unit, requestMic: () -> Unit, requestAlerts: () -> Unit, openBluetooth: () -> Unit
) {
    var tab by rememberSaveable { mutableStateOf(AppTab.HOME) }
    var detail by rememberSaveable { mutableStateOf<DetailPage?>(null) }
    val canPair = state.profile != null && tab == AppTab.DEVICES && state.openPeerId == null && detail == null
    DisposableEffect(model, canPair) {
        model.setDevicesVisible(canPair)
        onDispose { model.setDevicesVisible(false) }
    }
    LaunchedEffect(state.openPeerId) {
        if (state.openPeerId != null) {
            if (tab != AppTab.CHATS) tab = AppTab.INBOX
            detail = null
        }
    }
    val liveCall = state.liveCall
    if (liveCall?.phase == LiveCallPhase.INCOMING) {
        AlertDialog(
            onDismissRequest = model::endCall,
            title = { Text("Incoming voice call") },
            text = { Text(liveCall.peer.name) },
            confirmButton = {
                Button(onClick = { if (microphoneAllowed) model.answerCall() else requestMic() }) {
                    Text(if (microphoneAllowed) "Answer" else "Enable microphone")
                }
            },
            dismissButton = { TextButton(onClick = model::endCall) { Text("Decline") } }
        )
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it)
            model.notice(null)
        }
    }
    BackHandler(enabled = state.openPeerId != null || detail != null || tab != AppTab.HOME) {
        when {
            state.openPeerId != null -> model.viewConversation(null)
            detail == DetailPage.WALKIE_HISTORY -> detail = DetailPage.WALKIE_TALKIE
            detail != null -> detail = null
            else -> tab = AppTab.HOME
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (state.profile != null && state.openPeerId == null && detail == null) {
                NavigationBar {
                    AppTab.entries.forEach { destination ->
                        NavigationBarItem(selected = tab == destination, onClick = { tab = destination },
                            icon = { AppIcon(destination.icon) }, label = { Text(destination.label) })
                    }
                }
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                val profile = state.profile
                val openContact = state.contacts.firstOrNull { it.peer.id == state.openPeerId }
                if (liveCall != null && liveCall.phase != LiveCallPhase.INCOMING && openContact?.peer?.id != liveCall.peer.id) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { model.viewConversation(liveCall.peer.id) }, modifier = Modifier.weight(1f)) {
                            Text(if (liveCall.phase == LiveCallPhase.ACTIVE) "Return to call" else "Return to outgoing call")
                        }
                        TextButton(onClick = model::endCall) { Text("End") }
                    }
                }
                when {
                    profile == null -> Registration(model)
                    openContact != null -> Conversation(state, openContact, model, microphoneAllowed, requestMic)
                    detail == DetailPage.REQUESTS -> RequestsScreen(state, model, back = { detail = null }, openDevices = {
                        detail = null
                        tab = AppTab.DEVICES
                    })
                    detail == DetailPage.CALL_HISTORY -> CallHistory(state.calls, VoiceMode.LIVE_CALL) { detail = null }
                    detail == DetailPage.WALKIE_HISTORY -> CallHistory(state.calls, VoiceMode.WALKIE_TALKIE) { detail = DetailPage.WALKIE_TALKIE }
                    detail == DetailPage.WALKIE_TALKIE -> WalkieScreen(
                        state, model, microphoneAllowed, requestMic,
                        back = { model.releaseTalk(); detail = null },
                        history = { model.releaseTalk(); detail = DetailPage.WALKIE_HISTORY }
                    )
                    else -> when (tab) {
                        AppTab.HOME -> HomeScreen(state, profile, notificationsAllowed, startBluetooth, stopBluetooth,
                            openBluetooth, requestAlerts, { tab = AppTab.DEVICES }, { detail = DetailPage.WALKIE_TALKIE })
                        AppTab.INBOX -> InboxScreen(state, model::viewConversation, friends = { tab = AppTab.CHATS },
                            walkie = { detail = DetailPage.WALKIE_TALKIE }, history = { detail = DetailPage.CALL_HISTORY })
                        AppTab.CHATS -> FriendsScreen(state, model, { detail = DetailPage.REQUESTS }) { detail = DetailPage.CALL_HISTORY }
                        AppTab.DEVICES -> DevicesScreen(state, model, startBluetooth, openBluetooth) { detail = DetailPage.REQUESTS }
                        AppTab.GUIDE -> AboutScreen()
                    }
                }
            }
        }
    }
}

@Composable
private fun Registration(model: OfflineLinkModel) {
    var name by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().padding(bottom = 28.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("OfflineLink", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
        Text("Find nearby phones and message them offline.",
            modifier = Modifier.padding(top = 8.dp, bottom = 32.dp),
            style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(
            value = name,
            onValueChange = { if (it.length <= 32) name = it },
            label = { Text("Display name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { model.register(name) },
            enabled = validUsername(name.trim()),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
        ) { Text("Create offline identity") }
        Text("Your identity and message history are stored on this phone.",
            modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun SectionTitle(title: String) {
    Text(title, modifier = Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun PeerRow(peer: Peer, status: String, showFingerprint: Boolean = false, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(status, style = MaterialTheme.typography.bodyMedium)
            if (showFingerprint) Text("Fingerprint ${peer.id.take(16)}", style = MaterialTheme.typography.bodySmall)
            content()
        }
    }
}

@Composable
private fun Conversation(
    state: LinkUi, contact: Contact, model: OfflineLinkModel, microphoneAllowed: Boolean, requestMic: () -> Unit
) {
    val peer = contact.peer
    val reachable = contact.relationship == Relationship.FRIEND && peer.id in state.reachable
    val list = rememberLazyListState()
    var draft by rememberSaveable(peer.id) { mutableStateOf("") }
    var confirmRemoval by rememberSaveable(peer.id) { mutableStateOf(false) }
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) list.scrollToItem(state.messages.lastIndex)
    }
    if (confirmRemoval) {
        AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            title = { Text("Remove ${peer.name}?") },
            text = { Text("Your past messages will stay in this chat.") },
            confirmButton = {
                TextButton(onClick = {
                    model.contactAction(Kind.REMOVE, peer.id)
                    confirmRemoval = false
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoval = false }) { Text("Cancel") } }
        )
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { model.viewConversation(null) }) { Text("Back") }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(peer.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(routeLabel(state.reachable[peer.id]), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(enabled = reachable && state.liveCall == null && state.voicePeer == null,
                onClick = { if (microphoneAllowed) model.startCall(peer.id) else requestMic() }) {
                AppIcon(R.drawable.ic_call, Modifier.size(20.dp))
                Text("Call", Modifier.padding(start = 6.dp))
            }
        }
        state.liveCall?.takeIf { it.peer.id == peer.id && it.phase != LiveCallPhase.INCOMING }?.let { call ->
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (call.phase == LiveCallPhase.ACTIVE) "Voice call in progress" else "Calling…",
                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = model::endCall) { Text(if (call.phase == LiveCallPhase.ACTIVE) "End call" else "Cancel") }
                }
            }
        }
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp),
            state = list,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.messages.isEmpty()) item { Text("Messages will appear here.") }
            items(state.messages, key = { "${it.id}-${it.outgoing}" }) { message ->
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = if (message.outgoing) Alignment.End else Alignment.Start
                ) {
                    Surface(
                        color = if (message.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = if (message.outgoing) RoundedCornerShape(18.dp, 18.dp, 5.dp, 18.dp)
                            else RoundedCornerShape(18.dp, 18.dp, 18.dp, 5.dp),
                        modifier = Modifier.fillMaxWidth(0.82f)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(message.body)
                            val time = remember(message.createdAt) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(message.createdAt)) }
                            val label = if (message.outgoing) " · ${message.delivery.name.lowercase().replaceFirstChar { it.uppercase() }}" else ""
                            Text(time + label, style = MaterialTheme.typography.bodySmall,
                                color = if (message.delivery == Delivery.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.length <= maxMessageLength) draft = it },
                placeholder = { Text(if (reachable) "Message" else "Messaging unavailable") },
                enabled = reachable,
                maxLines = 4,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { if (model.sendMessage(peer.id, draft)) draft = "" },
                enabled = reachable && draft.isNotBlank()
            ) {
                AppIcon(R.drawable.ic_send, Modifier.size(18.dp))
                Text("Send", Modifier.padding(start = 6.dp))
            }
        }
        if (contact.relationship == Relationship.FRIEND) {
            TextButton(onClick = { confirmRemoval = true }) { Text("Remove friend") }
        }
    }
}

@Composable
internal fun TalkControl(peer: Peer, enabled: Boolean, talking: Boolean, model: OfflineLinkModel) {
    val touch = if (enabled) Modifier.pointerInput(peer.id) {
        detectTapGestures(onPress = {
            model.pressTalk(peer.id)
            try {
                tryAwaitRelease()
            } finally {
                model.releaseTalk()
            }
        })
    } else Modifier
    Surface(
        modifier = touch.semantics(mergeDescendants = true) {
            role = Role.Button
            if (!enabled) disabled()
            else onClick(label = if (talking) "Stop speaking" else "Start speaking") {
                if (talking) model.releaseTalk() else model.pressTalk(peer.id)
                true
            }
        },
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp),
        color = if (talking) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AppIcon(R.drawable.ic_mic, Modifier.size(20.dp))
            Text("Hold to talk", color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.48f))
        }
    }
}

internal fun routeLabel(reachable: Reachable?): String = when (val hops = reachable?.route?.hops) {
    null -> "Offline"
    1 -> "Online via Bluetooth"
    else -> "Online via $hops hops"
}

@Composable
private fun CallHistory(calls: List<CallRecord>, mode: VoiceMode, back: () -> Unit) {
    val conversations = remember(calls, mode) {
        val matching = calls.filter { it.mode == mode }
        if (mode == VoiceMode.LIVE_CALL) matching.map { VoiceConversation(listOf(it)) } else groupVoiceHistory(matching)
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            TextButton(onClick = back) { Text("Back") }
            SectionTitle(if (mode == VoiceMode.LIVE_CALL) "Call history" else "Walkie-talkie history")
        }
        if (conversations.isEmpty()) item { Text("No voice history yet.") }
        items(conversations, key = { "${it.first.peer.id}-${it.first.id}-${it.first.outgoing}" }) { conversation ->
            val call = conversation.first
            val count = conversation.bursts.size
            PeerRow(call.peer, if (count == 1) {
                if (call.outgoing) "Outgoing voice" else "Incoming voice"
            } else "Voice conversation") {
                val time = remember(call.startedAt) { DateFormat.getDateTimeInstance().format(Date(call.startedAt)) }
                Text(time, style = MaterialTheme.typography.bodySmall)
                if (count == 1) {
                    Text(call.result.name.lowercase().replaceFirstChar { it.uppercase() },
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("${conversation.sent} sent, ${conversation.received} received",
                        style = MaterialTheme.typography.bodySmall)
                    if (conversation.interrupted > 0) Text("${conversation.interrupted} interrupted",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (conversation.durationMillis > 0) {
                    Text("${(conversation.durationMillis / 1000).coerceAtLeast(1)} s of audio",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
