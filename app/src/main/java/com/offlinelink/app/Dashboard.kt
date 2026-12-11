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

internal enum class AppTab(val label: String, @DrawableRes val icon: Int) {
    HOME("Home", R.drawable.ic_home),
    CHATS("Chats", R.drawable.ic_chat),
    DEVICES("Devices", R.drawable.ic_bluetooth),
    GUIDE("Guide", R.drawable.ic_guide)
}

@Composable
internal fun AppIcon(@DrawableRes icon: Int, modifier: Modifier = Modifier, tint: Color = androidx.compose.material3.LocalContentColor.current) {
    Icon(painterResource(icon), contentDescription = null, modifier = modifier, tint = tint)
}

@Composable
internal fun HomeScreen(
    state: LinkUi, profile: Profile, notificationsAllowed: Boolean,
    enable: () -> Unit, pause: () -> Unit, openBluetooth: () -> Unit, alerts: () -> Unit,
    devices: () -> Unit, guide: () -> Unit
) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 20.dp)) {
        item {
            Text("OfflineLink", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text(profile.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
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
                Text("Allow Nearby devices access once. OfflineLink can then reconnect to paired friends when Bluetooth is on.",
                    style = MaterialTheme.typography.bodyMedium)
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
            Panel {
                SectionTitle("Message alerts")
                Text(if (notificationsAllowed) "Choose the message sound and lock-screen display in Android settings."
                    else "Allow notifications for a sound and a banner when a new message arrives.")
                OutlinedButton(onClick = alerts) { Text(if (notificationsAllowed) "Message alert settings" else "Enable notifications") }
            }
        }
        item {
            TextButton(onClick = guide) {
                AppIcon(R.drawable.ic_guide, Modifier.size(20.dp))
                Text("Setup and feature guide", Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
internal fun DevicesScreen(state: LinkUi, model: OfflineLinkModel, enable: () -> Unit, openBluetooth: () -> Unit) {
    val unconfirmed = state.reachable.values.filter { reachable ->
        state.contacts.none { it.peer.id == reachable.peer.id &&
            it.relationship in listOf(Relationship.FRIEND, Relationship.INCOMING, Relationship.OUTGOING) }
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 20.dp)) {
        item {
            ScreenTitle("Devices", "Pair phones and see who is reachable.")
        }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ConnectionIndicator(state.bluetoothActive && state.bluetoothCount == 0)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(connectionStatus(state), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(if (state.bluetoothActive) "Known Bluetooth friends reconnect automatically."
                            else "Connections pause while Bluetooth is off.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (!state.backgroundRunning) Button(onClick = enable) { Text("Enable background connection") }
                OutlinedButton(onClick = openBluetooth) { Text("Pair in Android settings") }
            }
        }
        if (state.bluetoothActive) {
            item {
                SectionTitle("Paired devices")
                Text("For a first connection, open Devices on both phones and connect from one phone.")
            }
            if (state.pairedPhones.isEmpty()) item { Text("Pair the two phones in Android Bluetooth settings, then return here.") }
            items(state.pairedPhones, key = { "paired-${it.address}" }) { phone ->
                Panel {
                    Text(phone.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    when (phone.state) {
                        BluetoothLinkState.IDLE -> OutlinedButton(onClick = { model.connectPaired(phone.address) }) { Text("Connect") }
                        BluetoothLinkState.CONNECTING -> TextButton(onClick = { model.disconnectPaired(phone.address) }) { Text("Connecting… Tap to cancel") }
                        BluetoothLinkState.CONNECTED -> TextButton(onClick = { model.disconnectPaired(phone.address) }) { Text("Connected. Disconnect") }
                    }
                }
            }
        }
        if (unconfirmed.isNotEmpty()) {
            item { SectionTitle("Reachable people") }
            items(unconfirmed, key = { "reachable-${it.peer.id}" }) { person ->
                PeerRow(person.peer, routeLabel(person)) {
                    Button(onClick = { model.contactAction(Kind.REQUEST, person.peer.id) }) { Text("Send friend request") }
                }
            }
        }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppIcon(R.drawable.ic_relay, Modifier.size(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Relay for nearby phones", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("Forward encrypted traffic between other phones.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(state.relay, model::setRelay, modifier = Modifier.semantics {
                        contentDescription = "Relay for nearby phones"
                    })
                }
            }
        }
    }
}

@Composable
internal fun ChatsScreen(state: LinkUi, model: OfflineLinkModel, openDevices: () -> Unit, showCalls: () -> Unit) {
    val friends = state.contacts.filter { it.relationship == Relationship.FRIEND }
    val requests = state.contacts.filter { it.relationship in listOf(Relationship.INCOMING, Relationship.OUTGOING) }
    val history = state.contacts.filter { it.lastActivity > 0 && it.relationship != Relationship.FRIEND }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 20.dp)) {
        item {
            ScreenTitle("Chats", "Messages and push-to-talk with friends.")
            TextButton(onClick = showCalls) {
                AppIcon(R.drawable.ic_mic, Modifier.size(18.dp))
                Text("Call history", Modifier.padding(start = 8.dp))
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
        if (friends.isEmpty()) item {
            Panel {
                Text("Connect a paired phone and send a friend request to start a conversation.")
                Button(onClick = openDevices) { Text("Open Devices") }
            }
        }
        items(friends, key = { "friend-${it.peer.id}" }) { contact ->
            PeerRow(contact.peer, routeLabel(state.reachable[contact.peer.id])) {
                TextButton(onClick = { model.viewConversation(contact.peer.id) }) { Text("Open conversation") }
            }
        }
        if (history.isNotEmpty()) {
            item { SectionTitle("Past conversations") }
            items(history, key = { "history-${it.peer.id}" }) { contact ->
                PeerRow(contact.peer, "History") {
                    TextButton(onClick = { model.viewConversation(contact.peer.id) }) { Text("View history") }
                }
            }
        }
    }
}

@Composable
internal fun GuideScreen(openDevices: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 20.dp)) {
        item { ScreenTitle("Guide", "Set up a phone, start a conversation, and help relay messages.") }
        item {
            Panel {
                SectionTitle("Connect for the first time")
                Text("1. Pair the phones in Android Bluetooth settings.")
                Text("2. Open Devices on both phones. Enable the background connection and allow Nearby devices access.")
                Text("3. On one phone, tap Connect under the paired phone. Under Reachable people, send a friend request. The other person can compare the fingerprint and accept from Chats.")
                Button(onClick = openDevices) { Text("Open Devices") }
            }
        }
        item {
            Panel {
                SectionTitle("Text and push-to-talk")
                Text("Open a friend’s chat. Type and send a message, or hold the microphone button until it says Talking. Release when you finish speaking.")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppIcon(R.drawable.ic_headphones, Modifier.size(20.dp))
                    Text("For a better push-to-talk experience, use headphones.")
                }
            }
        }
        item {
            Panel {
                SectionTitle("Receive in the background")
                Text("Leave background connection enabled and Bluetooth on. The app reconnects to known paired friends when it can reach them. Older friends may need one manual connection to be remembered.")
                Text("Enable message alerts on Home. Android controls the banner, sound, and lock-screen visibility. If the phone is powered off or OfflineLink was force-stopped, reopen the app after turning it back on.")
            }
        }
        item {
            Panel {
                SectionTitle("What relaying does")
                RelayDiagram(listOf("Phone A", "Relay B", "Phone C"), MaterialTheme.colorScheme.primary)
                Text("B needs a Bluetooth link to both A and C. Turn on Relay for nearby phones on B in Devices. A and C can then send encrypted messages and voice over two hops.")
                Text("Relaying can extend reach by using another phone and may use more battery.")
            }
        }
    }
}

@Composable
private fun ScreenTitle(title: String, subtitle: String) {
    Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    Text(subtitle, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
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
