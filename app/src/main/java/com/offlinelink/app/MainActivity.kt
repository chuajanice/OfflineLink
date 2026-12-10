package com.offlinelink.app

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private lateinit var model: OfflineLinkModel
    private val nearbyPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasNearbyPermissions()) model.startDiscovery()
        else model.notice("Nearby discovery is paused. Allow Bluetooth and Wi-Fi access to continue.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model = ViewModelProvider(this)[OfflineLinkModel::class.java]
        setContent {
            val state by model.state.collectAsState()
            OfflineLinkTheme {
                LinkScreen(state, model) {
                    if (hasNearbyPermissions()) model.startDiscovery()
                    else nearbyPermissions.launch(model.permissions())
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) model.stopDiscovery()
    }

    private fun hasNearbyPermissions(): Boolean {
        val permissions = model.permissions()
        return permissions.filter { it != android.Manifest.permission.ACCESS_COARSE_LOCATION }
            .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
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

@Composable
private fun LinkScreen(state: LinkUi, model: OfflineLinkModel, startDiscovery: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it)
            model.notice(null)
        }
    }
    BackHandler(enabled = state.openPeerId != null) { model.viewConversation(null) }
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
                    openContact != null -> Conversation(state, openContact, model)
                    else -> Home(state, profile, model, startDiscovery)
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
private fun Home(state: LinkUi, profile: Profile, model: OfflineLinkModel, startDiscovery: () -> Unit) {
    val requests = state.contacts.filter { it.relationship == Relationship.INCOMING || it.relationship == Relationship.OUTGOING }
    val friends = state.contacts.filter { it.relationship == Relationship.FRIEND }
    val pastContacts = state.contacts.filter { it.lastActivity > 0 && it.relationship != Relationship.FRIEND }
    val connected = state.connected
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
                        connected != null -> "Connected to ${connected.name}"
                        state.connecting != null || state.directGroupActive -> "Connecting…"
                        state.scanning -> "Discovering nearby phones"
                        else -> "Discovery is off"
                    }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (!state.scanning) {
                        Text("Enable Bluetooth and Wi-Fi on both phones. Nearby access lets OfflineLink find peers and connect directly.")
                        Button(onClick = startDiscovery) { Text("Start discovery") }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (connected != null || state.connecting != null || state.directGroupActive) {
                                Button(onClick = model::disconnect) { Text("Disconnect") }
                            }
                            OutlinedButton(onClick = model::stopDiscovery) { Text("Stop discovery") }
                        }
                    }
                    if (connected != null) {
                        when (state.contacts.firstOrNull { it.peer.id == connected.id }?.relationship) {
                            Relationship.FRIEND -> TextButton(onClick = { model.viewConversation(connected.id) }) { Text("Open conversation") }
                            Relationship.OUTGOING -> Text("Waiting for your friend to accept.")
                            Relationship.INCOMING -> Text("Review the incoming friend request below.")
                            else -> TextButton(onClick = { model.contactAction(Kind.REQUEST, connected.id) }) { Text("Send friend request") }
                        }
                    }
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
            PeerRow(contact.peer, if (connected?.id == contact.peer.id) "Online · Direct" else "Offline") {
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
                    connected?.id == nearby.peer.id -> "Online · Direct"
                    state.connecting == nearby.peer.id -> "Connecting"
                    nearby.bluetoothSeen -> "Discovered via Bluetooth and Wi-Fi Direct"
                    else -> "Discovered via Wi-Fi Direct"
                }) {
                    if (connected?.id != nearby.peer.id) {
                        OutlinedButton(
                            onClick = { model.connect(nearby.peer.id) },
                            enabled = connected == null && state.connecting == null && !state.directGroupActive
                        ) { Text("Connect") }
                    }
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
private fun Conversation(state: LinkUi, contact: Contact, model: OfflineLinkModel) {
    val peer = contact.peer
    val reachable = contact.relationship == Relationship.FRIEND && state.connected?.id == peer.id
    val list = rememberLazyListState()
    var draft by rememberSaveable(peer.id) { mutableStateOf("") }
    var confirmRemoval by rememberSaveable(peer.id) { mutableStateOf(false) }
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) list.scrollToItem(state.messages.lastIndex)
    }
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = { model.viewConversation(null) }) { Text("Back to friends") }
        Text(peer.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(if (reachable) "Online · Direct" else "Offline · History available",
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
