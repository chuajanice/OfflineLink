package com.offlinelink.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

/** Live call log or walkie-talkie history, depending on [mode]. */
@Composable
internal fun CallHistory(calls: List<CallRecord>, mode: VoiceMode, back: () -> Unit) {
    val c = olColors()
    val conversations = remember(calls, mode) {
        val matching = calls.filter { it.mode == mode }
        if (mode == VoiceMode.LIVE_CALL) matching.map { VoiceConversation(listOf(it)) } else groupVoiceHistory(matching)
    }
    val title = if (mode == VoiceMode.LIVE_CALL) "Call history" else "Walkie-Talkie history"
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        item { ScreenBar(title, onBack = back) }
        if (conversations.isEmpty()) item {
            Text("No ${if (mode == VoiceMode.LIVE_CALL) "calls" else "walkie-talkie activity"} yet.",
                style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
        items(conversations, key = { "${it.first.peer.id}-${it.first.id}-${it.first.outgoing}" }) { conversation ->
            val call = conversation.first
            val count = conversation.bursts.size
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(call.peer.name, size = 40.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(call.peer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (count == 1) {
                                if (call.outgoing) "Outgoing" else "Incoming"
                            } else {
                                "Conversation of $count bursts"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textSecondary
                        )
                    }
                }
                val time = remember(call.startedAt) { DateFormat.getDateTimeInstance().format(Date(call.startedAt)) }
                Text(time, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                if (count == 1) {
                    Text(call.result.name.lowercase().replaceFirstChar { it.uppercase() },
                        style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("${conversation.sent} sent, ${conversation.received} received",
                        style = MaterialTheme.typography.bodyMedium)
                    if (conversation.interrupted > 0) Text("${conversation.interrupted} interrupted",
                        style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                }
                if (conversation.durationMillis > 0) {
                    Text("${(conversation.durationMillis / 1000).coerceAtLeast(1)} s of audio",
                        style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                }
            }
        }
    }
}
