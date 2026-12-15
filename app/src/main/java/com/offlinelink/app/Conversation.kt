package com.offlinelink.app

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import java.util.Locale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import androidx.compose.material3.Icon

@Composable
internal fun Conversation(
    state: LinkUi,
    contact: Contact,
    model: OfflineLinkModel,
    microphoneAllowed: Boolean,
    requestMic: () -> Unit
) {
    val c = olColors()
    val peer = contact.peer
    val reachable = contact.relationship == Relationship.FRIEND && peer.id in state.reachable
    val canCall = reachable && state.liveCall == null && state.voicePeer == null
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
        ChatHeader(
            name = peer.name,
            status = if (reachable) routeLabel(state.reachable[peer.id]) else "Offline",
            online = reachable,
            onBack = { model.viewConversation(null) },
            canCall = canCall,
            onCall = { if (microphoneAllowed) model.startCall(peer.id) else requestMic() }
        )
        HorizontalDivider(color = c.divider)
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = list,
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.messages.isEmpty()) item {
                Text(
                    if (reachable) "No messages yet. Send a text to start." else "Connect with ${peer.name} to send messages.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.textSecondary,
                    modifier = Modifier.padding(vertical = 24.dp).fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
            }
            items(state.messages, key = { "${it.id}-${it.outgoing}" }) { message ->
                MessageBubble(message)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.length <= maxMessageLength) draft = it },
                placeholder = { Text(if (reachable) "Message" else "Messaging unavailable") },
                enabled = reachable,
                maxLines = 4,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.weight(1f)
            )
            FilledIconButton(
                onClick = { if (model.sendMessage(peer.id, draft)) draft = "" },
                enabled = reachable && draft.isNotBlank(),
                modifier = Modifier.size(52.dp)
            ) {
                AppIcon(R.drawable.ic_send, "Send message")
            }
        }
        if (contact.relationship == Relationship.FRIEND) {
            TextButton(
                onClick = { confirmRemoval = true },
                colors = ButtonDefaults.textButtonColors(contentColor = c.error),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) { Text("Remove friend") }
        }
    }
}

@Composable
private fun ChatHeader(
    name: String,
    status: String,
    online: Boolean,
    onBack: () -> Unit,
    canCall: Boolean,
    onCall: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) { AppIcon(R.drawable.ic_back, "Back to chats") }
        Avatar(name, size = 40.dp)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            PresenceLabel(online = online, text = status)
        }
        IconButton(onClick = onCall, enabled = canCall) {
            AppIcon(R.drawable.ic_call, "Start live call with $name")
        }
    }
}

@Composable
private fun MessageBubble(message: Message) {
    val c = olColors()
    val outgoing = message.outgoing
    val time = remember(message.createdAt) { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(message.createdAt)) }
    val bubble = if (outgoing) RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp) else RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start) {
        Surface(
            color = if (outgoing) c.accentSoft else c.surfaceRaised,
            contentColor = if (outgoing) c.onAccentSoft else c.textPrimary,
            shape = bubble,
            modifier = Modifier.heightIn(min = 40.dp).padding(horizontal = 0.dp)
        ) {
            Text(
                message.body,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyLarge
            )
        }
        Row(
            Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(time, style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
            if (outgoing) DeliveryLabel(message.delivery)
        }
    }
}

@Composable
private fun DeliveryLabel(delivery: Delivery) {
    val c = olColors()
    val (text, color) = when (delivery) {
        Delivery.SENDING -> "Sending" to c.textSecondary
        Delivery.SENT -> "Sent" to c.textSecondary
        Delivery.DELIVERED -> "Delivered" to c.textSecondary
        Delivery.FAILED -> "Not delivered" to c.error
    }
    Text(text, style = MaterialTheme.typography.labelSmall, color = color)
}

@Composable
internal fun OngoingCallScreen(call: LiveCall, back: () -> Unit, end: () -> Unit, requestOverlay: () -> Unit) {
    val c = olColors()
    val context = LocalContext.current
    val active = call.phase == LiveCallPhase.ACTIVE
    var seconds by remember(call.connectedAt) { mutableStateOf(0L) }
    LaunchedEffect(call.connectedAt) {
        while (active) {
            seconds = (SystemClock.elapsedRealtime() - call.connectedAt).coerceAtLeast(0L) / 1000
            delay(1000)
        }
    }
    Surface(Modifier.fillMaxSize(), color = c.background) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ScreenBar("OfflineLink call", onBack = back)
            Spacer(Modifier.weight(1f))
            Avatar(call.peer.name, size = 112.dp, emphasized = true)
            Spacer(Modifier.height(20.dp))
            Text(call.peer.name, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(
                if (active) String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60) else "Calling…",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 10.dp)
            )
            Spacer(Modifier.weight(1f))
            if (!Settings.canDrawOverlays(context)) {
                OutlinedButton(onClick = requestOverlay) { Text("Allow floating call card") }
            }
            Button(
                onClick = end,
                colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = c.background),
                modifier = Modifier.padding(top = 12.dp, bottom = 24.dp).heightIn(min = 52.dp)
            ) {
                AppIcon(R.drawable.ic_close, null, Modifier.size(20.dp))
                Text(if (active) "End call" else "Cancel call", Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** Full-screen incoming call. Answer and Decline are labeled, never icon-only. */
@Composable
internal fun IncomingCallScreen(
    call: LiveCall,
    microphoneAllowed: Boolean,
    answer: () -> Unit,
    requestMic: () -> Unit,
    decline: () -> Unit
) {
    val c = olColors()
    Surface(modifier = Modifier.fillMaxSize(), color = c.background) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))
            Avatar(call.peer.name, size = 112.dp, emphasized = true)
            Spacer(Modifier.height(20.dp))
            Text(call.peer.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center)
            Text("Incoming live call", style = MaterialTheme.typography.titleMedium, color = c.textPrimary,
                modifier = Modifier.padding(top = 8.dp))
            Text(
                "Calls use the active Bluetooth route.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = decline, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                    AppIcon(R.drawable.ic_close, null, Modifier.size(18.dp))
                    Text("Decline", Modifier.padding(start = 6.dp))
                }
                Button(
                    onClick = { if (microphoneAllowed) answer() else requestMic() },
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp)
                ) {
                    AppIcon(R.drawable.ic_call, null, Modifier.size(18.dp))
                    Text(if (microphoneAllowed) "Answer" else "Allow microphone", Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}
