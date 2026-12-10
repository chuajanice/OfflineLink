package com.offlinelink.app

import android.Manifest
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private lateinit var model: OfflineLinkModel
    private var microphoneAllowed by mutableStateOf(false)
    private var notificationsAllowed by mutableStateOf(false)
    private val nearbyPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasNearbyPermissions()) startCommunication()
        else model.notice("Nearby discovery is paused. Allow Bluetooth and Wi-Fi access to continue.")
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
            OfflineLinkTheme {
                LinkScreen(state, model, microphoneAllowed, notificationsAllowed,
                    startDiscovery = {
                        if (hasNearbyPermissions()) startCommunication()
                        else nearbyPermissions.launch(model.permissions())
                    },
                    stopDiscovery = { stopService(Intent(this, OfflineLinkService::class.java)) },
                    requestMic = { microphonePermissions.launch(Manifest.permission.RECORD_AUDIO) },
                    openBluetooth = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                    requestAlerts = {
                        if (Build.VERSION.SDK_INT >= 33) notificationPermissions.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model.setActivityVisible(true)
        microphoneAllowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        notificationsAllowed = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    override fun onPause() {
        model.setActivityVisible(false)
        super.onPause()
    }

    private fun startCommunication() {
        try {
            ContextCompat.startForegroundService(this, Intent(this, OfflineLinkService::class.java))
        } catch (_: Exception) {
            model.notice("Android could not start offline communication. Reopen the app and try again.")
        }
    }

    private fun hasNearbyPermissions(): Boolean = model.permissions()
        .filter { it != Manifest.permission.ACCESS_COARSE_LOCATION }
        .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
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

@Composable
private fun LinkScreen(
    state: LinkUi, model: OfflineLinkModel, microphoneAllowed: Boolean, notificationsAllowed: Boolean,
    startDiscovery: () -> Unit, stopDiscovery: () -> Unit, requestMic: () -> Unit, requestAlerts: () -> Unit, openBluetooth: () -> Unit
) {
    var showCalls by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it)
            model.notice(null)
        }
    }
    BackHandler(enabled = state.openPeerId != null || showCalls) {
        if (showCalls) showCalls = false else model.viewConversation(null)
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                val profile = state.profile
                val openContact = state.contacts.firstOrNull { it.peer.id == state.openPeerId }
                when {
                    profile == null -> Registration(model)
                    openContact != null -> Conversation(state, openContact, model, microphoneAllowed, requestMic)
                    showCalls -> CallHistory(state.calls) { showCalls = false }
                    else -> Home(state, profile, model, notificationsAllowed, startDiscovery, stopDiscovery, requestAlerts, openBluetooth) {
                        showCalls = true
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
private fun Home(
    state: LinkUi, profile: Profile, model: OfflineLinkModel, notificationsAllowed: Boolean,
    startDiscovery: () -> Unit, stopDiscovery: () -> Unit, requestAlerts: () -> Unit, openBluetooth: () -> Unit, showCalls: () -> Unit
) {
    val requests = state.contacts.filter { it.relationship == Relationship.INCOMING || it.relationship == Relationship.OUTGOING }
    val friends = state.contacts.filter { it.relationship == Relationship.FRIEND }
    val pastContacts = state.contacts.filter { it.lastActivity > 0 && it.relationship != Relationship.FRIEND }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(top = 18.dp, bottom = 4.dp)) {
                Text("OfflineLink", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text("${profile.name} · ${profile.id.take(16)}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(when {
                        state.hosting -> "Starting a group…"
                        state.connecting != null -> "Connecting…"
                        state.groupOwner -> "Hosting · ${state.directCount} direct links"
                        state.directCount > 0 -> "Connected · ${state.directCount} direct link"
                        state.directGroupActive -> "Reconnecting to group owner…"
                        state.scanning -> "Discovering nearby phones"
                        else -> "Discovery is off"
                    }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    state.voiceStatus?.let { Text(it) }
                    if (!state.scanning) {
                        Text("Turn on Bluetooth and Wi-Fi to find nearby phones.")
                        Button(onClick = startDiscovery) { Text("Start discovery") }
                    } else {
                        if (state.directGroupActive || state.hosting || state.connecting != null) {
                            Button(onClick = model::disconnect) { Text("Leave Wi-Fi group") }
                        } else {
                            Button(onClick = model::host) { Text("Host a group") }
                        }
                        OutlinedButton(onClick = stopDiscovery) { Text("Stop discovery") }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Relay for nearby phones", style = MaterialTheme.typography.titleMedium)
                    Text("Forward encrypted traffic while offline communication is active.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = state.relay, onCheckedChange = model::setRelay)
            }
            TextButton(onClick = showCalls) { Text("Call history") }
            if (!notificationsAllowed) TextButton(onClick = requestAlerts) { Text("Enable message and voice alerts") }
        }
        if (state.scanning) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Paired Bluetooth bridge", style = MaterialTheme.typography.titleMedium)
                        Text("Connect phones across Wi-Fi Direct groups.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = state.bluetoothEnabled, onCheckedChange = model::setBluetoothBridge)
                }
                if (state.bluetoothEnabled) {
                    Text("${state.bluetoothCount} paired Bluetooth links")
                    TextButton(onClick = openBluetooth) { Text("Pair a phone in Android settings") }
                }
            }
            if (state.bluetoothEnabled) {
                items(state.pairedPhones, key = { "paired-${it.address}" }) { phone ->
                    OutlinedButton(onClick = { model.connectPaired(phone.address) }) { Text("Connect to ${phone.name}") }
                }
            }
        }
        if (requests.isNotEmpty()) {
            item { SectionTitle("Friend requests") }
            items(requests, key = { "request-${it.peer.id}" }) { contact ->
                PeerRow(contact.peer, if (contact.relationship == Relationship.INCOMING) "Incoming request" else "Awaiting acceptance") {
                    if (contact.relationship == Relationship.INCOMING) {
                        Text("Compare this fingerprint with the other phone before accepting.",
                            style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { model.contactAction(Kind.ACCEPT, contact.peer.id) }) { Text("Accept") }
                            OutlinedButton(onClick = { model.contactAction(Kind.DECLINE, contact.peer.id) }) { Text("Decline") }
                        }
                    }
                }
            }
        }
        item { SectionTitle("Friends") }
        if (friends.isEmpty()) item { Text("Connect to someone nearby and send a friend request to start a conversation.") }
        items(friends, key = { "friend-${it.peer.id}" }) { contact ->
            PeerRow(contact.peer, routeLabel(state.reachable[contact.peer.id])) {
                TextButton(onClick = { model.viewConversation(contact.peer.id) }) { Text("Open conversation") }
            }
        }
        if (state.scanning) {
            item { SectionTitle("Nearby devices") }
            if (state.nearby.isEmpty()) {
                item {
                    Text(if (state.bluetoothOnly > 0) "Bluetooth detected nearby OfflineLink phones. Waiting for Wi-Fi Direct details."
                        else "Ask the other person to start discovery on their phone.")
                }
            }
            items(state.nearby, key = { "nearby-${it.peer.id}" }) { nearby ->
                PeerRow(nearby.peer, when {
                    nearby.peer.id in state.reachable -> routeLabel(state.reachable[nearby.peer.id])
                    state.connecting == nearby.peer.id -> "Connecting"
                    nearby.bluetoothSeen -> "Discovered via Bluetooth and Wi-Fi Direct"
                    else -> "Discovered via Wi-Fi Direct"
                }) {
                    if (nearby.peer.id !in state.reachable) {
                        OutlinedButton(
                            onClick = { model.connect(nearby.peer.id) },
                            enabled = !state.hosting && state.connecting == null && (!state.directGroupActive || state.groupOwner)
                        ) { Text("Connect") }
                    }
                }
            }
        }
        val newPeers = state.reachable.values.filter { route ->
            state.contacts.none { it.peer.id == route.peer.id && it.relationship in
                listOf(Relationship.FRIEND, Relationship.INCOMING, Relationship.OUTGOING) }
        }
        if (newPeers.isNotEmpty()) {
            item { SectionTitle("Reachable people") }
            items(newPeers, key = { "reachable-${it.peer.id}" }) { reachable ->
                PeerRow(reachable.peer, routeLabel(reachable)) {
                    TextButton(onClick = { model.contactAction(Kind.REQUEST, reachable.peer.id) }) { Text("Send friend request") }
                }
            }
        }
        if (pastContacts.isNotEmpty()) {
            item { SectionTitle("Past conversations") }
            items(pastContacts, key = { "history-${it.peer.id}" }) { contact ->
                PeerRow(contact.peer, "History") {
                    TextButton(onClick = { model.viewConversation(contact.peer.id) }) { Text("View history") }
                }
            }
        }
        item { Spacer(Modifier.padding(bottom = 12.dp)) }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(title, modifier = Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun PeerRow(peer: Peer, status: String, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(status, style = MaterialTheme.typography.bodyMedium)
            Text(peer.id.take(16), style = MaterialTheme.typography.bodySmall)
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
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = { model.viewConversation(null) }) { Text("Back to friends") }
        Text(peer.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(if (reachable) routeLabel(state.reachable[peer.id]) else "Offline · History available",
            style = MaterialTheme.typography.bodyMedium)
        if (contact.lastActivity > 0 && state.now - contact.lastActivity >= inactivityMillis) {
            Text("Inactive for at least 5 minutes", style = MaterialTheme.typography.bodySmall)
        }
        if (contact.relationship == Relationship.FRIEND) {
            if (confirmRemoval) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        model.contactAction(Kind.REMOVE, peer.id)
                        confirmRemoval = false
                    }) { Text("Confirm removal") }
                    TextButton(onClick = { confirmRemoval = false }) { Text("Cancel") }
                }
            } else {
                TextButton(onClick = { confirmRemoval = true }) { Text("Remove friend") }
            }
        }
        if (state.voicePeer == peer.id) state.voiceStatus?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (contact.relationship == Relationship.FRIEND) {
            if (reachable && !microphoneAllowed) {
                OutlinedButton(onClick = requestMic) { Text("Enable push-to-talk") }
            } else {
                TalkControl(
                    peer, reachable && microphoneAllowed, state.voicePeer == peer.id, model
                )
            }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp))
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
                        shape = RoundedCornerShape(14.dp),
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
        OutlinedTextField(
            value = draft,
            onValueChange = { if (it.length <= maxMessageLength) draft = it },
            placeholder = { Text(if (reachable) "Type a message" else "Connect to this friend to send a message") },
            enabled = reachable,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { if (model.sendMessage(peer.id, draft)) draft = "" },
            enabled = reachable && draft.isNotBlank(),
            modifier = Modifier.align(Alignment.End).padding(top = 8.dp, bottom = 10.dp)
        ) { Text("Send") }
    }
}

@Composable
private fun TalkControl(peer: Peer, enabled: Boolean, talking: Boolean, model: OfflineLinkModel) {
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
        Text("Hold to talk", modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.48f))
    }
}

private fun routeLabel(reachable: Reachable?): String = when (val hops = reachable?.route?.hops) {
    null -> "Offline"
    1 -> if (reachable.radio == StreamLink.Radio.BLUETOOTH) "Online · Bluetooth" else "Online · Wi-Fi Direct"
    else -> "Online · $hops hops"
}

@Composable
private fun CallHistory(calls: List<CallRecord>, back: () -> Unit) {
    val conversations = remember(calls) { groupVoiceHistory(calls) }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            TextButton(onClick = back) { Text("Back to friends") }
            SectionTitle("Call history")
        }
        if (conversations.isEmpty()) item { Text("Push-to-talk conversations will appear here.") }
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
