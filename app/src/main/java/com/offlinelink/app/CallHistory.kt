package com.offlinelink.app

internal data class VoiceConversation(val bursts: List<CallRecord>) {
    val first get() = bursts.first()
    val sent get() = bursts.count { it.outgoing }
    val received get() = bursts.size - sent
    val interrupted get() = bursts.count { it.result != CallResult.COMPLETED }
    val durationMillis get() = bursts.sumOf { it.durationMillis }
}

internal fun groupVoiceHistory(calls: List<CallRecord>): List<VoiceConversation> {
    val conversations = mutableListOf<MutableList<CallRecord>>()
    val latest = mutableMapOf<String, MutableList<CallRecord>>()
    for (call in calls.sortedBy { it.startedAt }) {
        val previous = latest[call.peer.id]
        val lastBurst = previous?.last()
        val gap = lastBurst?.let { call.startedAt - (it.startedAt + it.durationMillis) }
        if (previous != null && gap != null && gap <= 60_000L) {
            previous.add(call)
        } else {
            val conversation = mutableListOf(call)
            latest[call.peer.id] = conversation
            conversations.add(conversation)
        }
    }
    return conversations.asReversed().map(::VoiceConversation)
}
