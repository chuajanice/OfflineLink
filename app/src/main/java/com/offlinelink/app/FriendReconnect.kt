package com.offlinelink.app

internal fun preferIncoming(localId: String, peerId: String): Boolean = localId > peerId

/** Chooses among bonded, authenticated friends. Unknown Android pairings require user action. */
internal class FriendReconnect {
    private data class Attempt(val tries: Int, val nextAt: Long)
    private val attempts = mutableMapOf<String, Attempt>()

    fun next(
        localId: String, startedAt: Long, now: Long, phones: List<PairedPhone>,
        friends: Map<String, String>, reachable: Set<String>, paused: Set<String>
    ): PairedPhone? {
        if (phones.any { it.state == BluetoothLinkState.CONNECTING } ||
            phones.count { it.state == BluetoothLinkState.CONNECTED } >= 4) return null
        attempts.keys.retainAll(friends.keys)
        val phone = phones.asSequence()
            .filter { it.state == BluetoothLinkState.IDLE && it.address !in paused }
            .mapNotNull { phone ->
                val id = friends[phone.address]?.takeIf { it !in reachable } ?: return@mapNotNull null
                val initialDelay = if (preferIncoming(localId, id)) 18_000L else 0L
                val readyAt = attempts[phone.address]?.nextAt ?: startedAt + initialDelay
                if (now >= readyAt) phone to readyAt else null
            }
            .minByOrNull { it.second }?.first ?: return null
        val tries = (attempts[phone.address]?.tries ?: 0) + 1
        val delay = minOf(90_000L, 15_000L * (1 shl (tries - 1).coerceAtMost(3)))
        attempts[phone.address] = Attempt(tries, now + delay)
        return phone
    }

    fun connected(address: String) {
        attempts.remove(address)
    }

    fun clear() = attempts.clear()
}
