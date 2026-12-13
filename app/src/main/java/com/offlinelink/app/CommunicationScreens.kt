package com.offlinelink.app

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun InboxScreen(
    state: LinkUi, openChat: (String) -> Unit, friends: () -> Unit, walkie: () -> Unit, history: () -> Unit
) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 20.dp)) {
        item {
            Text("Chats", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                OutlinedButton(onClick = walkie) { Text("Walkie-Talkie") }
                TextButton(onClick = history) { Text("Call history") }
            }
        }
        if (state.conversations.isEmpty()) item {
            Text("Your conversations will appear here.")
            Button(onClick = friends) { Text("Open Friends") }
        }
        items(state.conversations, key = { it.peer.id }) { chat ->
            Surface(onClick = { openChat(chat.peer.id) }, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(Modifier.size(42.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(chat.peer.name.trim().take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(chat.peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (chat.outgoing) "You: ${chat.preview}" else chat.preview,
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val date = remember(chat.createdAt) { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(chat.createdAt)) }
                    Text(date, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
internal fun WalkieScreen(
    state: LinkUi, model: OfflineLinkModel, microphoneAllowed: Boolean, requestMic: () -> Unit,
    back: () -> Unit, history: () -> Unit
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val friends = state.contacts.filter { it.relationship.canCommunicate() }
    val contact = friends.firstOrNull { it.peer.id == selected }
    val friendsOnline = friends.filter { it.peer.id in state.reachable }
    val canTalk = contact?.peer?.id in state.reachable && state.liveCall == null

    DisposableEffect(selected, canTalk) {
        onDispose { model.releaseTalk() }
    }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 20.dp)) {
        item {
            TextButton(onClick = back) { Text("Back") }
            Text("Walkie-Talkie", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            TextButton(onClick = history) { Text("Voice history") }
        }
        if (contact != null) item {
            Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(contact.peer.name, style = MaterialTheme.typography.titleLarge)
                    Text(routeLabel(state.reachable[contact.peer.id]), style = MaterialTheme.typography.bodyMedium)
                    if (state.voicePeer == contact.peer.id) state.voiceStatus?.let { Text(it) }
                    if (canTalk && !microphoneAllowed) {
                        Button(onClick = requestMic) { Text("Enable microphone") }
                    } else {
                        TalkControl(contact.peer, canTalk && microphoneAllowed, state.voicePeer == contact.peer.id, model)
                    }
                    Text("Use headphones for clearer audio.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { SectionTitle("Choose an online friend") }
        if (friendsOnline.isEmpty()) item { Text("No friends are online.") }
        items(friendsOnline, key = { it.peer.id }) { friend ->
            PeerRow(friend.peer, routeLabel(state.reachable[friend.peer.id])) {
                TextButton(onClick = { selected = friend.peer.id }, enabled = selected != friend.peer.id) {
                    Text(if (selected == friend.peer.id) "Selected" else "Select")
                }
            }
        }
    }
}
