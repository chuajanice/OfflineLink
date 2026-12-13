package com.offlinelink.app

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Keep saved navigation identifiers across upgrades.
internal enum class AppTab(val label: String, @DrawableRes val icon: Int) {
    HOME("Home", R.drawable.ic_home),
    INBOX("Chats", R.drawable.ic_chat),
    CHATS("Friends", R.drawable.ic_person),
    DEVICES("Devices", R.drawable.ic_bluetooth),
    GUIDE("About", R.drawable.ic_guide)
}

@Composable
internal fun AppIcon(@DrawableRes icon: Int, modifier: Modifier = Modifier, tint: Color = androidx.compose.material3.LocalContentColor.current) {
    Icon(painterResource(icon), contentDescription = null, modifier = modifier, tint = tint)
}

@Composable
internal fun HomeScreen(
    state: LinkUi, profile: Profile, notificationsAllowed: Boolean,
    enable: () -> Unit, pause: () -> Unit, openBluetooth: () -> Unit, alerts: () -> Unit,
    devices: () -> Unit, walkie: () -> Unit
) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 20.dp)) {
        item {
            Text("OfflineLink", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(profile.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
            Text("Fingerprint ${profile.id.take(16)}", style = MaterialTheme.typography.bodySmall)
        }
        item {
            Surface(color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RelayDiagram(listOf("You", "Friend"), MaterialTheme.colorScheme.onPrimary)
                    Text("Connect over Bluetooth", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Send texts and use push-to-talk with nearby friends without internet or mobile data.")
                }
            }
        }
        item {
            Panel {
                SectionTitle("Stay reachable")
                Text(connectionStatus(state), fontWeight = FontWeight.SemiBold)
                when {
                    !state.backgroundRunning -> Button(onClick = enable) { Text("Enable background connection") }
                    !state.radioOn -> Button(onClick = openBluetooth) { Text("Open Bluetooth settings") }
                    else -> Button(onClick = devices) { Text("Manage devices") }
                }
                if (state.backgroundRunning) {
                    TextButton(onClick = pause) { Text("Pause background connection") }
                }
            }
        }
        item {
            OutlinedButton(onClick = walkie, modifier = Modifier.fillMaxWidth()) {
                AppIcon(R.drawable.ic_mic, Modifier.size(20.dp))
                Text("Walkie-Talkie", Modifier.padding(start = 8.dp))
            }
        }
        item {
            Panel {
                SectionTitle("Message alerts")
                OutlinedButton(onClick = alerts) { Text(if (notificationsAllowed) "Message alert settings" else "Enable notifications") }
            }
        }
    }
}

@Composable
internal fun DevicesScreen(
    state: LinkUi, model: OfflineLinkModel, enable: () -> Unit,
    openBluetooth: () -> Unit, openRequests: () -> Unit
) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 20.dp)) {
        item {
            ScreenTitle("Devices")
        }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ConnectionIndicator(state.bluetoothActive && state.bluetoothCount == 0)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(connectionStatus(state), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
                if (!state.backgroundRunning) Button(onClick = enable) { Text("Enable background connection") }
                OutlinedButton(onClick = openBluetooth) { Text("Pair in Android settings") }
            }
        }
        item {
            TextButton(onClick = openRequests) { Text("Friend requests") }
        }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppIcon(R.drawable.ic_relay, Modifier.size(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Automatic relay", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("Help forward encrypted messages and voice.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(state.relay, model::setRelay, modifier = Modifier.semantics {
                        contentDescription = "Automatic relay"
                    })
                }
            }
        }
        if (state.bluetoothActive) {
            item {
                SectionTitle("Paired devices")
                Text("Open Devices on both phones. Connect from one.", style = MaterialTheme.typography.bodySmall)
            }
            if (state.pairedPhones.isEmpty()) item { Text("No paired devices.", style = MaterialTheme.typography.bodyMedium) }
            items(state.pairedPhones, key = { "paired-${it.address}" }) { phone ->
                Panel {
                    Text(phone.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    when (phone.state) {
                        BluetoothLinkState.IDLE -> OutlinedButton(onClick = { model.connectPaired(phone.address) }) { Text("Connect") }
                        BluetoothLinkState.CONNECTING -> {
                            Text("Connecting…", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { model.disconnectPaired(phone.address) }) { Text("Cancel") }
                        }
                        BluetoothLinkState.CONNECTED -> {
                            Text("Connected", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { model.disconnectPaired(phone.address) }) { Text("Disconnect") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FriendsScreen(state: LinkUi, model: OfflineLinkModel, openRequests: () -> Unit, showCalls: () -> Unit) {
    val (online, offline) = state.contacts.filter { it.relationship.canCommunicate() }
        .partition { it.peer.id in state.reachable }
    val history = state.contacts.filter { it.lastActivity > 0 && !it.relationship.canCommunicate() }
    val incomingCount = state.contacts.count { it.relationship == Relationship.INCOMING }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 20.dp)) {
        item {
            ScreenTitle("Friends")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = openRequests) {
                    Text(if (incomingCount == 0) "Requests" else "Requests ($incomingCount)")
                }
                TextButton(onClick = showCalls) { Text("Call history") }
            }
        }
        item { SectionTitle("Online (${online.size})") }
        if (online.isEmpty()) item { Text("No friends are online.", style = MaterialTheme.typography.bodyMedium) }
        items(online, key = { "friend-${it.peer.id}" }) { contact ->
            PeerRow(contact.peer, routeLabel(state.reachable[contact.peer.id])) {
                TextButton(onClick = { model.viewConversation(contact.peer.id) }) {
                    AppIcon(R.drawable.ic_chat, Modifier.size(18.dp))
                    Text("Open chat", Modifier.padding(start = 8.dp))
                }
            }
        }
        item { SectionTitle("Offline (${offline.size})") }
        if (offline.isEmpty()) item { Text("No offline friends.", style = MaterialTheme.typography.bodyMedium) }
        items(offline, key = { "friend-${it.peer.id}" }) { contact ->
            PeerRow(contact.peer, "Offline") {
                TextButton(onClick = { model.viewConversation(contact.peer.id) }) {
                    AppIcon(R.drawable.ic_chat, Modifier.size(18.dp))
                    Text("View chat", Modifier.padding(start = 8.dp))
                }
            }
        }
        if (history.isNotEmpty()) {
            item { SectionTitle("Past conversations") }
            items(history, key = { "history-${it.peer.id}" }) { contact ->
                PeerRow(contact.peer, "History") {
                    TextButton(onClick = { model.viewConversation(contact.peer.id) }) {
                        AppIcon(R.drawable.ic_chat, Modifier.size(18.dp))
                        Text("View chat", Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun RequestsScreen(state: LinkUi, model: OfflineLinkModel, back: () -> Unit, openDevices: () -> Unit) {
    val incoming = state.contacts.filter { it.relationship == Relationship.INCOMING }
    val sent = state.contacts.filter { it.relationship == Relationship.OUTGOING }
    val available = state.reachable.values.filter { person ->
        state.contacts.none { it.peer.id == person.peer.id &&
            it.relationship in listOf(Relationship.FRIEND, Relationship.INCOMING, Relationship.OUTGOING) }
    }.sortedBy { it.peer.name.lowercase() }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 20.dp)) {
        item {
            TextButton(onClick = back) { Text("Back") }
            ScreenTitle("Friend requests")
        }
        item { SectionTitle("Received") }
        if (incoming.isEmpty()) item { Text("No incoming requests.", style = MaterialTheme.typography.bodyMedium) }
        items(incoming, key = { "incoming-${it.peer.id}" }) { contact ->
            PeerRow(contact.peer, "Incoming request", showFingerprint = true) {
                Text("Compare the fingerprint before accepting.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.contactAction(Kind.ACCEPT, contact.peer.id) }) { Text("Accept") }
                    OutlinedButton(onClick = { model.contactAction(Kind.DECLINE, contact.peer.id) }) { Text("Decline") }
                }
            }
        }
        if (sent.isNotEmpty()) {
            item { SectionTitle("Sent") }
            items(sent, key = { "sent-${it.peer.id}" }) { contact ->
                PeerRow(contact.peer, "Awaiting acceptance") {}
            }
        }
        item { SectionTitle("Add a friend") }
        if (available.isEmpty()) item {
            Text("Connect a phone in Devices to find people nearby.", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = openDevices) { Text("Open Devices") }
        }
        items(available, key = { "available-${it.peer.id}" }) { person ->
            PeerRow(person.peer, routeLabel(person), showFingerprint = true) {
                TextButton(onClick = { model.contactAction(Kind.REQUEST, person.peer.id) }) { Text("Send request") }
            }
        }
    }
}

@Composable
internal fun AboutScreen() {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 20.dp)) {
        item { ScreenTitle("About") }
        item {
            Panel {
                SectionTitle("Bluetooth connections")
                Text("Pair in Android settings. Keep Devices open on both phones for the first connection. OfflineLink can reconnect to known friends while Bluetooth is on.")
            }
        }
        item {
            Panel {
                SectionTitle("Friends and voice")
                Text("Send a friend request before chatting or calling. Open a chat to start a live call, or choose Walkie-Talkie to hold and speak.")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppIcon(R.drawable.ic_headphones, Modifier.size(20.dp))
                    Text("Use headphones for clearer push-to-talk.")
                }
            }
        }
        item {
            Panel {
                SectionTitle("Background alerts")
                Text("Enable background connection and message alerts on Home. Android controls the sound, banner, and lock-screen display.")
            }
        }
        item {
            Panel {
                SectionTitle("Automatic relay")
                RelayDiagram(listOf("Phone A", "Relay B", "Phone C"), MaterialTheme.colorScheme.primary)
                Text("With links to A and C, B can relay their encrypted messages and voice. A and C still need to be friends. Turn off Automatic relay in Devices to opt out.")
            }
        }
    }
}

@Composable
private fun ScreenTitle(title: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) { content() }
    }
}

private fun connectionStatus(state: LinkUi): String = when {
    !state.backgroundRunning -> "Background connection paused"
    !state.radioOn -> "Waiting for Bluetooth"
    !state.bluetoothActive -> "Starting Bluetooth connection"
    state.bluetoothCount == 1 -> "1 direct Bluetooth link"
    state.bluetoothCount > 1 -> "${state.bluetoothCount} direct Bluetooth links"
    state.hasPairedFriends -> "Looking for paired friends"
    else -> "Ready for a paired phone"
}

@Composable
private fun ConnectionIndicator(searching: Boolean) {
    val color = MaterialTheme.colorScheme.primary
    val pulse = if (searching) {
        val transition = rememberInfiniteTransition(label = "Bluetooth activity")
        val animated by transition.animateFloat(0.55f, 1f, infiniteRepeatable(tween(1450), RepeatMode.Restart), label = "pulse")
        animated
    } else 0.78f
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(color.copy(alpha = 0.19f), radius = size.minDimension * 0.48f * pulse,
                style = Stroke(width = 1.5.dp.toPx()))
            drawCircle(color.copy(alpha = 0.11f), radius = size.minDimension * 0.31f)
        }
        AppIcon(R.drawable.ic_bluetooth, Modifier.size(22.dp), tint = color)
    }
}

@Composable
private fun RelayDiagram(people: List<String>, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        people.forEachIndexed { index, label ->
            if (index > 0) Canvas(Modifier.size(width = 28.dp, height = 30.dp)) {
                drawLine(tint.copy(alpha = 0.6f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2),
                    strokeWidth = 2.dp.toPx())
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(Modifier.size(36.dp), color = tint.copy(alpha = 0.13f), shape = CircleShape) {
                    Box(contentAlignment = Alignment.Center) {
                        AppIcon(if (people.size == 3 && index == 1) R.drawable.ic_relay else R.drawable.ic_person,
                            Modifier.size(20.dp), tint = tint)
                    }
                }
                Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
            }
        }
    }
}
