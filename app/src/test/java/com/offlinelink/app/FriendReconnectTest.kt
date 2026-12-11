package com.offlinelink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FriendReconnectTest {
    private val friend = PairedPhone("AA", "Friend", BluetoothLinkState.IDLE)
    private val stranger = PairedPhone("BB", "Unknown pairing", BluetoothLinkState.IDLE)
    private val saved = mapOf(friend.address to "z")

    @Test
    fun onlyDialsRememberedBondedFriendsWhoNeedAConnection() {
        val reconnect = FriendReconnect()
        assertNull(reconnect.next("a", 0, 60_000, listOf(stranger), saved, emptySet(), emptySet()))
        assertNull(reconnect.next("a", 0, 60_000, listOf(friend), saved, setOf("z"), emptySet()))
        assertNull(reconnect.next("a", 0, 60_000, listOf(friend), saved, emptySet(), setOf("AA")))
        assertNull(reconnect.next("a", 0, 60_000,
            listOf(friend, stranger.copy(state = BluetoothLinkState.CONNECTING)), saved, emptySet(), emptySet()))
        assertEquals(friend, reconnect.next("a", 0, 60_000, listOf(stranger, friend), saved, emptySet(), emptySet()))
    }

    @Test
    fun backsOffFailuresAndClearsBackoffWhenTheFriendConnects() {
        val reconnect = FriendReconnect()
        fun due(now: Long) = reconnect.next("a", 0, now, listOf(friend), saved, emptySet(), emptySet())
        assertEquals(friend, due(0))
        assertNull(due(14_999))
        assertEquals(friend, due(15_000))
        assertNull(due(44_999))
        reconnect.connected(friend.address)
        assertEquals(friend, due(16_000))
    }

    @Test
    fun givesThePreferredDialerTimeToOpenTheLinkFirst() {
        val reconnect = FriendReconnect()
        val reverse = mapOf(friend.address to "a")
        assertNull(reconnect.next("z", 100, 18_099, listOf(friend), reverse, emptySet(), emptySet()))
        assertEquals(friend, reconnect.next("z", 100, 18_100, listOf(friend), reverse, emptySet(), emptySet()))
    }
}
