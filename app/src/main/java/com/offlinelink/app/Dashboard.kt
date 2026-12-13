package com.offlinelink.app

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Keep these identifiers stable. GUIDE is no longer in the bottom bar but stays so older saved state still restores.
internal enum class AppTab(val label: String, @DrawableRes val icon: Int) {
    HOME("Home", R.drawable.ic_home),
    INBOX("Chats", R.drawable.ic_chat),
    CHATS("Friends", R.drawable.ic_person),
    DEVICES("Devices", R.drawable.ic_bluetooth),
    GUIDE("About", R.drawable.ic_guide)
}

internal val primaryTabs = listOf(AppTab.HOME, AppTab.INBOX, AppTab.CHATS, AppTab.DEVICES)

@Composable
internal fun HomeScreen(
    state: LinkUi,
    profile: Profile,
    enable: () -> Unit,
    pause: () -> Unit,
    openBluetooth: () -> Unit,
    devices: () -> Unit,
    chats: () -> Unit,
    walkie: () -> Unit,
    settings: () -> Unit
) {
    val c = olColors()
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("OfflineLink", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text(profile.name, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                }
                IconButton(onClick = settings) { AppIcon(R.drawable.ic_settings, "Settings") }
            }
        }
        item {
            Text(
                "Send texts and talk with nearby friends over Bluetooth, with no internet or mobile data.",
                style = MaterialTheme.typography.bodyLarge,
                color = c.textSecondary
            )
        }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ConnectionIndicator(searching = state.backgroundRunning && state.radioOn && state.bluetoothCount == 0)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(connectionStatus(state), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Pair phones in Android Bluetooth settings first. Full guidance is in Settings, under About.",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary
                        )
                    }
                }
                when {
                    !state.backgroundRunning -> Button(onClick = enable, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Turn on background connection")
                    }
                    !state.radioOn -> Button(onClick = openBluetooth, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Open Bluetooth settings")
                    }
                    else -> OutlinedButton(onClick = devices, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Manage devices")
                    }
                }
                if (state.backgroundRunning) {
                    TextButton(onClick = pause) { Text("Pause connection") }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EntryTile(
                    icon = R.drawable.ic_chat,
                    title = "Chats",
                    body = "${state.conversations.size} conversation${if (state.conversations.size == 1) "" else "s"}",
                    onClick = chats,
                    modifier = Modifier.weight(1f)
                )
                EntryTile(
                    icon = R.drawable.ic_mic,
                    title = "Walkie-Talkie",
                    body = "Hold to talk with an online friend",
                    onClick = walkie,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun EntryTile(
    @DrawableRes icon: Int,
    title: String,
    body: String,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val c = olColors()
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 132.dp),
        shape = RoundedCornerShape(20.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.divider),
        shadowElevation = 6.dp
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                AppIcon(icon, modifier = Modifier.size(20.dp), tint = c.onAccentSoft)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(body, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        }
    }
}

private class DeviceGuide(
    val title: String,
    val body: String,
    val actionLabel: String? = null,
    val action: (() -> Unit)? = null,
    val searching: Boolean = false
)

@Composable
internal fun DevicesScreen(
    state: LinkUi,
    model: OfflineLinkModel,
    permitted: Boolean,
    enable: () -> Unit,
    openBluetooth: () -> Unit,
    openRequests: () -> Unit
) {
    val c = olColors()
    val incoming = state.contacts.count { it.relationship == Relationship.INCOMING }
    val sent = state.contacts.count { it.relationship == Relationship.OUTGOING }
    val guide = when {
        !permitted -> DeviceGuide("Nearby devices access needed", "Allow Nearby devices so OfflineLink can use Bluetooth.", "Allow Nearby devices", enable)
        !state.radioOn -> DeviceGuide("Bluetooth is off", "Turn on Bluetooth to reach paired friends.", "Open Bluetooth settings", openBluetooth)
        !state.backgroundRunning -> DeviceGuide("Background connection paused", "Turn it on to keep receiving texts and calls.", "Turn on background connection", enable)
        state.bluetoothCount > 0 -> DeviceGuide(connectionStatus(state), "Messages can travel over these direct links.")
        state.pairedPhones.isEmpty() -> DeviceGuide(
            "No paired phones found",
            "Pair a phone in Android Bluetooth settings, then open Devices on both phones.",
            "Pair in Android settings",
            openBluetooth
        )
        else -> DeviceGuide(connectionStatus(state), "Keep Devices open on both phones for the first connection.", searching = state.bluetoothActive)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)
    ) {
        item {
            Text("Devices", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "Connect with phones you have paired in Android settings.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.textSecondary,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ConnectionIndicator(searching = guide.searching)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(guide.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(guide.body, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                    }
                }
                val label = guide.actionLabel
                val run = guide.action
                if (label != null && run != null) {
                    OutlinedButton(onClick = run, modifier = Modifier.heightIn(min = 48.dp)) { Text(label) }
                }
            }
        }
        item {
            NavRow(
                icon = R.drawable.ic_request,
                title = "Friend requests",
                subtitle = when {
                    incoming > 0 -> "$incoming waiting for your answer"
                    sent > 0 -> "$sent awaiting acceptance"
                    else -> "No pending requests"
                },
                onClick = openRequests
            )
        }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppIcon(R.drawable.ic_relay, modifier = Modifier.size(24.dp), tint = c.accentText)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Automatic relay: ${if (state.relay) "On" else "Off"}",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("Help forward messages between nearby OfflineLink devices.",
                            style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    }
                    Switch(
                        checked = state.relay,
                        onCheckedChange = model::setRelay,
                        modifier = Modifier.semantics { contentDescription = "Automatic relay" }
                    )
                }
            }
        }
        if (state.bluetoothActive) {
            item {
                SectionLabel("Paired phones")
                Text("Open Devices on both phones. Connect from one.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            if (state.pairedPhones.isEmpty()) item {
                Text("No paired phones yet.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            }
            items(state.pairedPhones, key = { "paired-${it.address}" }) { phone ->
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(phone.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f), maxLines = 1)
                    }
                    when (phone.state) {
                        BluetoothLinkState.IDLE -> {
                            PresenceLabel(online = false, text = "Paired, not connected")
                            OutlinedButton(onClick = { model.connectPaired(phone.address) }) { Text("Connect") }
                        }
                        BluetoothLinkState.CONNECTING -> {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("Reconnecting…", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                            }
                            TextButton(onClick = { model.disconnectPaired(phone.address) }) { Text("Cancel") }
                        }
                        BluetoothLinkState.CONNECTED -> {
                            PresenceLabel(online = true, text = "Connected")
                            TextButton(onClick = { model.disconnectPaired(phone.address) }) { Text("Disconnect") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FriendsScreen(
    state: LinkUi,
    model: OfflineLinkModel,
    openRequests: () -> Unit,
    showCalls: () -> Unit,
    openWalkie: (String) -> Unit
) {
    val c = olColors()
    val friends = state.contacts.filter { it.relationship.canCommunicate() }
    val (online, offline) = friends.partition { it.peer.id in state.reachable }
    val history = state.contacts.filter { it.lastActivity > 0 && !it.relationship.canCommunicate() }
    val incomingCount = state.contacts.count { it.relationship == Relationship.INCOMING }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)
    ) {
        item {
            Text("Friends", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = openRequests, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (incomingCount == 0) "Requests" else "Requests ($incomingCount)")
                }
                TextButton(onClick = showCalls, modifier = Modifier.heightIn(min = 48.dp)) { Text("Call history") }
            }
        }
        if (friends.isEmpty()) item {
            EmptyState(
                icon = R.drawable.ic_person,
                title = "No friends yet",
                body = "Send a friend request from Requests, then accept it on the other phone."
            ) {
                Button(onClick = openRequests) { Text("Open requests") }
            }
        }
        item { SectionLabel("Online (${online.size})") }
        if (friends.isNotEmpty() && online.isEmpty()) item {
            Text("No friends are online right now.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
        items(online, key = { "friend-${it.peer.id}" }) { contact ->
            FriendRow(contact, routeLabel(state.reachable[contact.peer.id]), online = true) {
                IconButton(onClick = { model.viewConversation(contact.peer.id) }) {
                    AppIcon(R.drawable.ic_chat, "Message ${contact.peer.name}")
                }
                IconButton(onClick = { openWalkie(contact.peer.id) }) {
                    AppIcon(R.drawable.ic_mic, "Walkie-Talkie with ${contact.peer.name}")
                }
            }
        }
        item { SectionLabel("Offline (${offline.size})") }
        if (friends.isNotEmpty() && offline.isEmpty()) item {
            Text("No offline friends.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
        items(offline, key = { "friend-${it.peer.id}" }) { contact ->
            FriendRow(contact, "Offline", online = false) {
                IconButton(onClick = { model.viewConversation(contact.peer.id) }) {
                    AppIcon(R.drawable.ic_chat, "Open chat with ${contact.peer.name}")
                }
            }
        }
        if (history.isNotEmpty()) {
            item { SectionLabel("Past conversations") }
            items(history, key = { "history-${it.peer.id}" }) { contact ->
                FriendRow(contact, "Past conversation", online = false) {
                    IconButton(onClick = { model.viewConversation(contact.peer.id) }) {
                        AppIcon(R.drawable.ic_chat, "Open chat with ${contact.peer.name}")
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendRow(contact: Contact, status: String, online: Boolean, actions: @Composable RowScope.() -> Unit) {
    Panel(inset = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(contact.peer.name)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(contact.peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1)
                PresenceLabel(online = online, text = status)
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

@Composable
internal fun RequestsScreen(state: LinkUi, model: OfflineLinkModel, back: () -> Unit, openDevices: () -> Unit) {
    val c = olColors()
    val incoming = state.contacts.filter { it.relationship == Relationship.INCOMING }
    val sent = state.contacts.filter { it.relationship == Relationship.OUTGOING }
    val available = state.reachable.values.filter { person ->
        state.contacts.none { it.peer.id == person.peer.id &&
            it.relationship in listOf(Relationship.FRIEND, Relationship.INCOMING, Relationship.OUTGOING) }
    }.sortedBy { it.peer.name.lowercase() }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        item { ScreenBar("Friend requests", onBack = back) }
        item { SectionLabel("Received") }
        if (incoming.isEmpty()) item {
            Text("No incoming requests.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
        items(incoming, key = { "incoming-${it.peer.id}" }) { contact ->
            Panel {
                Text(contact.peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Fingerprint ${contact.peer.id.take(16)}", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                Text("Compare the fingerprint with your friend before accepting.", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.contactAction(Kind.ACCEPT, contact.peer.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Accept")
                    }
                    OutlinedButton(onClick = { model.contactAction(Kind.DECLINE, contact.peer.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Decline")
                    }
                }
            }
        }
        if (sent.isNotEmpty()) {
            item { SectionLabel("Sent") }
            items(sent, key = { "sent-${it.peer.id}" }) { contact ->
                Panel {
                    Text(contact.peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    PresenceLabel(online = false, text = "Awaiting acceptance")
                }
            }
        }
        item { SectionLabel("Add a friend") }
        if (available.isEmpty()) item {
            Text("Connect a phone in Devices to find people nearby.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            TextButton(onClick = openDevices) { Text("Open Devices") }
        }
        items(available, key = { "available-${it.peer.id}" }) { person ->
            Panel {
                Text(person.peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                PresenceLabel(online = true, text = routeLabel(person))
                Text("Fingerprint ${person.peer.id.take(16)}", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                Button(onClick = { model.contactAction(Kind.REQUEST, person.peer.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Send request")
                }
            }
        }
    }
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
            drawCircle(color.copy(alpha = 0.25f), radius = size.minDimension * 0.48f * pulse, style = Stroke(width = 1.5.dp.toPx()))
            drawCircle(color.copy(alpha = 0.14f), radius = size.minDimension * 0.31f)
        }
        AppIcon(R.drawable.ic_bluetooth, modifier = Modifier.size(22.dp), tint = color)
    }
}

internal fun connectionStatus(state: LinkUi): String = when {
    !state.backgroundRunning -> "Background connection paused"
    !state.radioOn -> "Waiting for Bluetooth"
    !state.bluetoothActive -> "Starting Bluetooth connection"
    state.bluetoothCount == 1 -> "1 direct Bluetooth link"
    state.bluetoothCount > 1 -> "${state.bluetoothCount} direct Bluetooth links"
    state.hasPairedFriends -> "Looking for paired friends"
    else -> "Ready for a paired phone"
}
