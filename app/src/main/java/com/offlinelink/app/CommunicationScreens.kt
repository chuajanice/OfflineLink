package com.offlinelink.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.selectable
import java.text.DateFormat
import java.util.Date

@Composable
internal fun InboxScreen(
    state: LinkUi,
    openChat: (String) -> Unit,
    friends: () -> Unit,
    newChat: () -> Unit,
    walkie: () -> Unit
) {
    val c = olColors()
    val conversations = state.conversations.sortedByDescending { it.createdAt }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        item {
            ScreenBar("Chats") {
                IconButton(onClick = walkie) { AppIcon(R.drawable.ic_mic, "Walkie-Talkie") }
                IconButton(onClick = newChat) { AppIcon(R.drawable.ic_edit, "New chat") }
            }
        }
        if (conversations.isEmpty()) item {
            EmptyState(
                icon = R.drawable.ic_chat,
                title = "No chats yet",
                body = "Texts with your friends will appear here, newest first."
            ) {
                Button(onClick = newChat) { Text("Start a new chat") }
            }
        }
        items(conversations, key = { it.peer.id }) { chat ->
            Surface(
                onClick = { openChat(chat.peer.id) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.divider)
            ) {
                Row(
                    Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Avatar(chat.peer.name)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            chat.peer.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            if (chat.outgoing) "You: ${chat.preview}" else chat.preview,
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        formatStamp(chat.createdAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = c.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
internal fun NewChatScreen(state: LinkUi, openChat: (String) -> Unit, back: () -> Unit, openFriends: () -> Unit) {
    val c = olColors()
    val friends = state.contacts
        .filter { it.relationship.canCommunicate() }
        .sortedWith(compareByDescending<Contact> { it.peer.id in state.reachable }.thenBy { it.peer.name.lowercase() })
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        item { ScreenBar("New chat", onBack = back) }
        item {
            Text("Choose a friend to message.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
        if (friends.isEmpty()) item {
            EmptyState(
                icon = R.drawable.ic_person,
                title = "No friends yet",
                body = "Add a friend first. Only accepted friends can receive texts."
            ) {
                Button(onClick = openFriends) { Text("Open Friends") }
            }
        }
        items(friends, key = { it.peer.id }) { contact ->
            val online = contact.peer.id in state.reachable
            Surface(
                onClick = { openChat(contact.peer.id) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.divider)
            ) {
                Row(
                    Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Avatar(contact.peer.name)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(contact.peer.name, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        PresenceLabel(online = online, text = routeLabel(state.reachable[contact.peer.id]))
                    }
                }
            }
        }
    }
}

/** What the walkie-talkie control can do right now. Derived from the real voice state. */
internal enum class TalkStage(val label: String) {
    READY("Ready"), CONNECTING("Connecting"), TALKING("Recording"), SENDING("Sending"), RECEIVING("Receiving"), UNAVAILABLE("Unavailable")
}

internal fun talkStage(state: LinkUi, peerId: String?): TalkStage {
    val status = state.voiceStatus
    return when {
        status != null && status.startsWith(listeningPrefix) -> TalkStage.RECEIVING
        peerId == null || peerId !in state.reachable || state.liveCall != null -> TalkStage.UNAVAILABLE
        status == null || state.voicePeer != peerId -> TalkStage.READY
        status == waitingStatus -> TalkStage.CONNECTING
        status == sendingStatus -> TalkStage.SENDING
        status.startsWith(talkingPrefix) -> TalkStage.TALKING
        else -> TalkStage.READY
    }
}

@Composable
internal fun WalkieScreen(
    state: LinkUi,
    model: OfflineLinkModel,
    microphoneAllowed: Boolean,
    requestMic: () -> Unit,
    initialPeer: String?,
    back: () -> Unit,
    history: () -> Unit
) {
    val c = olColors()
    var selected by rememberSaveable { mutableStateOf(initialPeer) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val friends = state.contacts.filter { it.relationship.canCommunicate() }
    val contact = friends.firstOrNull { it.peer.id == selected }
    val peerId = contact?.peer?.id
    val stage = talkStage(state, peerId)
    val canTalk = stage == TalkStage.READY || stage == TalkStage.CONNECTING || stage == TalkStage.TALKING
    val recent = state.calls
        .filter { it.mode == VoiceMode.WALKIE_TALKIE }
        .sortedByDescending { it.startedAt }
        .take(3)

    // Leaving this screen or switching friends always ends any transmission.
    DisposableEffect(peerId, canTalk) {
        onDispose { model.releaseTalk() }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        item {
            ScreenBar("Walkie-Talkie", onBack = { model.releaseTalk(); back() }) {
                IconButton(onClick = history) { AppIcon(R.drawable.ic_history, "Voice history") }
            }
        }
        item {
            RecipientCard(
                contact = contact,
                online = peerId != null && peerId in state.reachable,
                status = peerId?.let { routeLabel(state.reachable[it]) } ?: "Offline",
                choosing = choosing,
                onToggle = { choosing = !choosing }
            )
        }
        if (choosing || contact == null) {
            item { FriendPicker(state, friends.size, selected) { id ->
                selected = id
                choosing = false
            } }
        }
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StagePill(stage)
                if (microphoneAllowed) {
                    TalkButton(
                        enabled = canTalk,
                        talking = stage == TalkStage.TALKING,
                        connecting = stage == TalkStage.CONNECTING,
                        peerKey = peerId,
                        press = { peerId?.let { model.pressTalk(it) } },
                        release = { model.releaseTalk() }
                    )
                } else {
                    Button(onClick = requestMic, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Allow microphone to talk")
                    }
                }
                Text("Hold to talk", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    stageHint(stage, contact?.peer?.name, state.liveCall != null),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.textSecondary,
                    textAlign = TextAlign.Center
                )
                // Accessible alternative to press-and-hold, with the same transmission limits.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { peerId?.let { model.pressTalk(it) } },
                        enabled = microphoneAllowed && stage == TalkStage.READY,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Start talking") }
                    OutlinedButton(
                        onClick = { model.releaseTalk() },
                        enabled = stage == TalkStage.CONNECTING || stage == TalkStage.TALKING,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Stop talking") }
                }
            }
        }
        item { IconLine(R.drawable.ic_headphones, "For clearer audio, use headphones.") }
        item { SectionLabel("Recent") }
        if (recent.isEmpty()) item {
            Text("No walkie-talkie activity yet.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        items(recent, key = { it.id }) { call ->
            Text(
                "${if (call.outgoing) "Sent to" else "Received from"} ${call.peer.name} · " +
                    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(call.startedAt)),
                style = MaterialTheme.typography.bodySmall,
                color = c.textSecondary
            )
        }
        item { TextButton(onClick = history) { Text("See voice history") } }
    }
}

@Composable
private fun RecipientCard(
    contact: Contact?,
    online: Boolean,
    status: String,
    choosing: Boolean,
    onToggle: () -> Unit
) {
    val c = olColors()
    Panel {
        if (contact != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(contact.peer.name)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(contact.peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    PresenceLabel(online = online, text = if (online) status else "Offline")
                }
                TextButton(onClick = onToggle, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (choosing) "Close" else "Change")
                }
            }
        } else {
            Text("Talking to", style = MaterialTheme.typography.labelLarge, color = c.textSecondary)
            Text("No friend selected", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Button(onClick = onToggle, modifier = Modifier.heightIn(min = 48.dp)) { Text("Choose a friend") }
        }
    }
}

@Composable
private fun FriendPicker(state: LinkUi, friendCount: Int, selected: String?, onSelect: (String) -> Unit) {
    val c = olColors()
    val friends = state.contacts
        .filter { it.relationship.canCommunicate() }
        .sortedWith(compareByDescending<Contact> { it.peer.id in state.reachable }.thenBy { it.peer.name.lowercase() })
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Choose a friend")
        when {
            friendCount == 0 -> EmptyState(
                icon = R.drawable.ic_person,
                title = "No friends yet",
                body = "Add a friend from Friends before using Walkie-Talkie."
            )
            friends.none { it.peer.id in state.reachable } -> EmptyState(
                icon = R.drawable.ic_bluetooth,
                title = "No friends are online",
                body = "Walkie-Talkie reaches friends within Bluetooth range."
            )
        }
        friends.forEach { friend ->
            val online = friend.peer.id in state.reachable
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                shape = RoundedCornerShape(16.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.divider),
                onClick = { if (online) onSelect(friend.peer.id) }
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(friend.peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        PresenceLabel(
                            online = online,
                            text = if (online) routeLabel(state.reachable[friend.peer.id]) else "Offline"
                        )
                    }
                    if (friend.peer.id == selected) {
                        Text("Selected", style = MaterialTheme.typography.labelLarge, color = c.accentText)
                    } else if (online) {
                        Text("Select", style = MaterialTheme.typography.labelLarge, color = c.accentText)
                    }
                }
            }
        }
    }
}

@Composable
private fun StagePill(stage: TalkStage) {
    val c = olColors()
    val dot = when (stage) {
        TalkStage.READY -> c.success
        TalkStage.CONNECTING -> c.warning
        TalkStage.TALKING, TalkStage.SENDING -> c.accentFill
        TalkStage.RECEIVING -> c.accentText
        TalkStage.UNAVAILABLE -> c.outline
    }
    Surface(shape = RoundedCornerShape(50), color = c.surfaceRaised) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Text(stage.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                color = c.textPrimary)
        }
    }
}

private fun stageHint(stage: TalkStage, name: String?, liveCall: Boolean): String = when (stage) {
    TalkStage.READY -> "Press and hold to speak${name?.let { " with $it" } ?: ""}."
    TalkStage.CONNECTING -> "Waiting for ${name ?: "your friend"} to be ready."
    TalkStage.TALKING -> "Release to send. Recordings can run up to one minute."
    TalkStage.SENDING -> "Waiting for the other phone to confirm the full recording."
    TalkStage.RECEIVING -> "Playback starts once the complete recording arrives."
    TalkStage.UNAVAILABLE -> when {
        name == null -> "Choose an online friend to start."
        liveCall -> "A live call is in progress."
        else -> "$name is offline. Walkie-Talkie needs an online friend."
    }
}

/** Large circular control. Press shows instant feedback; waves appear only once audio transmission is confirmed. */
@Composable
private fun TalkButton(
    enabled: Boolean,
    talking: Boolean,
    connecting: Boolean,
    peerKey: String?,
    press: () -> Unit,
    release: () -> Unit
) {
    val c = olColors()
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "press"
    )
    val buttonFill = if (c.isDark) c.accentFill else c.accentSoft
    val buttonIcon = if (c.isDark) c.onAccentFill else c.onAccentSoft
    val gesture = if (enabled && peerKey != null) {
        Modifier.pointerInput(peerKey) {
            detectTapGestures(onPress = {
                pressed = true
                press()
                try {
                    tryAwaitRelease()
                } finally {
                    pressed = false
                    release()
                }
            })
        }
    } else {
        Modifier
    }
    Box(
        Modifier
            .size(232.dp)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(listOf(c.glow, Color.Transparent), radius = size.minDimension / 2f),
                    radius = size.minDimension / 2f,
                    alpha = if (talking) 1f else 0.6f
                )
            },
        contentAlignment = Alignment.Center
    ) {
        if (talking) TalkWaves(c.accentFill)
        Box(
            Modifier
                .size(164.dp)
                .scale(scale)
                .shadow(elevation = 10.dp, shape = CircleShape, ambientColor = c.shadow, spotColor = c.shadow)
                .clip(CircleShape)
                .background(if (enabled) buttonFill else c.surfaceRaised)
                .then(gesture)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = "Hold to talk"
                    if (!enabled) {
                        disabled()
                    } else {
                        onClick(label = if (talking || connecting) "Stop talking" else "Start talking") {
                            if (talking || connecting) release() else press()
                            true
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            AppIcon(R.drawable.ic_mic, null, Modifier.size(56.dp), tint = if (enabled) buttonIcon else c.textSecondary)
        }
    }
}

@Composable
private fun TalkWaves(color: Color) {
    if (animationsEnabled()) AnimatedWaves(color) else StaticWave(color)
}

@Composable
private fun AnimatedWaves(color: Color) {
    val transition = rememberInfiniteTransition(label = "talk waves")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    Canvas(Modifier.fillMaxSize()) {
        val inner = 82.dp.toPx()
        val outer = size.minDimension / 2f
        for (i in 0 until 3) {
            val p = (phase + i / 3f) % 1f
            drawCircle(
                color = color,
                radius = inner + (outer - inner) * p,
                alpha = (1f - p) * 0.55f,
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}

@Composable
private fun StaticWave(color: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val inner = 82.dp.toPx()
        drawCircle(color = color, radius = (inner + size.minDimension / 2f) / 2f, alpha = 0.5f,
            style = Stroke(width = 2.dp.toPx()))
    }
}
