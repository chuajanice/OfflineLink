package com.offlinelink.app

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

internal data class NearbyPeer(val peer: Peer, val bluetoothSeen: Boolean)
internal data class LinkUi(
    val profile: Profile? = null,
    val scanning: Boolean = false,
    val nearby: List<NearbyPeer> = emptyList(),
    val bluetoothOnly: Int = 0,
    val connected: Peer? = null,
    val connecting: String? = null,
    val directGroupActive: Boolean = false,
    val contacts: List<Contact> = emptyList(),
    val openPeerId: String? = null,
    val messages: List<Message> = emptyList(),
    val now: Long = System.currentTimeMillis(),
    val notice: String? = null
)

internal class OfflineLinkModel(application: Application) : AndroidViewModel(application) {
    private val handler = Handler(Looper.getMainLooper())
    private val store = LocalStore(application)
    private val mutable = MutableStateFlow(LinkUi())
    val state = mutable.asStateFlow()
    private val seen = mutableMapOf<String, Long>()
    private val candidates = mutableMapOf<String, Candidate>()
    private val pendingMessages = mutableMapOf<String, Long>()
    private val discovery = Discovery(application, { prefix ->
        if (state.value.scanning) seen[prefix] = SystemClock.elapsedRealtime()
    }, ::notice)
    private val wifi = WifiDirect(application, { peer, address ->
        candidates[peer.id] = Candidate(peer, address, SystemClock.elapsedRealtime())
        updateNearby()
    }, ::onGroup, ::notice)
    private var group: DirectGroup? = null
    private var transport: DirectTransport? = null
    private var link: DirectTransport.Link? = null
    private var expectedPeer: Peer? = null
    private var connectionDeadline = 0L
    private var lastHeartbeat = 0L
    private var lastDiscovery = 0L

    private val tick = object : Runnable {
        override fun run() {
            refreshConnection()
            handler.postDelayed(this, 1000)
        }
    }

    init {
        useStore {
            store.failInterruptedMessages()
            mutable.value = mutable.value.copy(profile = store.profile())
            refreshContacts()
        }
        handler.post(tick)
    }

    fun register(rawName: String) {
        val name = rawName.trim()
        if (state.value.profile != null) return
        if (!validUsername(name)) {
            notice("Enter a display name between 1 and 32 characters.")
            return
        }
        useStore {
            mutable.value = mutable.value.copy(profile = store.register(name), notice = "Your offline identity is ready.")
        }
    }

    fun permissions(): Array<String> = arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_ADVERTISE,
        Manifest.permission.BLUETOOTH_CONNECT,
        *(if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
          else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    )

    fun startDiscovery() {
        val profile = state.value.profile ?: return
        if (state.value.scanning) return
        mutable.value = mutable.value.copy(scanning = true, notice = "Looking for nearby OfflineLink phones.")
        try {
            val bluetoothReady = discovery.start(profile.id)
            val wifiReady = wifi.start(profile)
            lastDiscovery = SystemClock.elapsedRealtime()
            if (!bluetoothReady && !wifiReady) mutable.value = mutable.value.copy(scanning = false)
        } catch (_: SecurityException) {
            stopDiscovery()
            notice("Allow nearby device access in Android Settings to discover peers.")
        }
    }

    fun stopDiscovery() {
        disconnect()
        discovery.stop()
        wifi.stop()
        seen.clear()
        candidates.clear()
        mutable.value = mutable.value.copy(scanning = false, nearby = emptyList(), bluetoothOnly = 0)
    }

    fun connect(peerId: String) {
        if (!state.value.scanning || group != null || expectedPeer != null) return
        val candidate = candidates[peerId] ?: return notice("This device is no longer in discovery range.")
        expectedPeer = candidate.peer
        connectionDeadline = SystemClock.elapsedRealtime() + 45_000
        mutable.value = mutable.value.copy(connecting = candidate.peer.id, notice = "Approve the Wi-Fi Direct invitation on the other phone.")
        try {
            wifi.connect(candidate, ::clearSelection)
        } catch (_: SecurityException) {
            clearSelection()
            notice("Allow nearby device access first.")
        }
    }

    fun disconnect() {
        closeTransport()
        clearSelection()
        runCatching { wifi.disconnect() }
    }

    private fun onGroup(value: DirectGroup?) {
        if (group == value) return
        closeTransport()
        if (value == null) {
            clearSelection()
            if (state.value.scanning) notice("The Wi-Fi Direct group disconnected. Select the device to reconnect.")
            return
        }
        val profile = state.value.profile ?: return
        group = value
        mutable.value = mutable.value.copy(directGroupActive = true)
        connectionDeadline = SystemClock.elapsedRealtime() + 45_000
        val active = DirectTransport(value, profile, expectedPeer?.id,
            onConnected = { peer, session -> handler.post {
                if (group == value && activeTransport(session)) onConnected(peer, session)
            } },
            onPacket = { session, packet -> handler.post {
                if (link === session) onPacket(packet)
            } },
            onDisconnected = { session -> handler.post {
                if (link === session) {
                    markDisconnected()
                    connectionDeadline = SystemClock.elapsedRealtime() + 45_000
                    mutable.value = mutable.value.copy(connecting = expectedPeer?.id)
                }
            } },
            onError = { message -> handler.post { if (group == value) notice(message) } }
        )
        transport = active
        active.start()
    }

    private fun activeTransport(session: DirectTransport.Link): Boolean = transport?.owns(session) == true

    private fun onConnected(peer: Peer, session: DirectTransport.Link) {
        link = session
        connectionDeadline = 0
        lastHeartbeat = 0
        if (expectedPeer == null) expectedPeer = peer
        mutable.value = mutable.value.copy(connected = peer, connecting = null, notice = "Connected directly to ${peer.name}.")
        useStore {
            store.pendingContactActions(peer.id).forEach(::send)
            refreshContacts()
        }
    }

    fun viewConversation(peerId: String?) = useStore {
        mutable.value = mutable.value.copy(openPeerId = peerId)
        refreshMessages()
    }

    fun contactAction(kind: Kind, id: String) = useStore {
        val current = store.contact(id)
        val connected = state.value.connected?.takeIf { it.id == id }
        val peer = connected ?: current?.peer ?: return@useStore
        val relationship = when {
            kind == Kind.REQUEST && connected != null && current?.relationship in listOf(null, Relationship.DECLINED, Relationship.REMOVED) -> Relationship.OUTGOING
            kind == Kind.ACCEPT && current?.relationship == Relationship.INCOMING -> Relationship.FRIEND
            kind == Kind.DECLINE && current?.relationship == Relationship.INCOMING -> Relationship.DECLINED
            kind == Kind.REMOVE && current?.relationship == Relationship.FRIEND -> Relationship.REMOVED
            else -> return@useStore
        }
        val packet = Packet(kind, UUID.randomUUID().toString())
        store.queueContactAction(peer, relationship, packet)
        if (connected != null) send(packet)
        refreshContacts()
        notice(when (kind) {
            Kind.REQUEST -> "Waiting for ${peer.name} to accept the friend request."
            Kind.ACCEPT -> "${peer.name} was added to your friends."
            Kind.DECLINE -> "Friend request declined."
            else -> "${peer.name} was removed from your friends."
        })
    }

    fun sendMessage(peerId: String, rawBody: String): Boolean {
        val body = rawBody.trim()
        if (body.isEmpty() || body.length > maxMessageLength || state.value.connected?.id != peerId ||
            state.value.contacts.none { it.peer.id == peerId && it.relationship == Relationship.FRIEND }) return false
        return useStore {
            val id = UUID.randomUUID().toString()
            store.saveMessage(Message(id, peerId, true, body, System.currentTimeMillis(), Delivery.SENDING))
            pendingMessages[id] = SystemClock.elapsedRealtime() + 15_000
            send(Packet(Kind.TEXT, id, body))
            refreshMessages()
        }
    }

    private fun onPacket(packet: Packet) {
        val peer = state.value.connected ?: return
        useStore {
            when (packet.kind) {
                Kind.REQUEST, Kind.ACCEPT, Kind.DECLINE, Kind.REMOVE -> {
                    store.receiveContactAction(peer, packet)
                    send(Packet(Kind.CONTROL_ACK, packet.reference))
                    refreshContacts()
                }
                Kind.CONTROL_ACK -> store.acknowledgeContactAction(peer.id, packet.reference)
                Kind.TEXT -> if (store.contact(peer.id)?.relationship == Relationship.FRIEND) {
                    send(Packet(Kind.RECEIVED, packet.reference))
                    store.saveMessage(Message(packet.reference, peer.id, false, packet.body, System.currentTimeMillis(), Delivery.DELIVERED))
                    send(Packet(Kind.DELIVERED, packet.reference))
                    refreshContacts()
                    refreshMessages()
                }
                Kind.RECEIVED -> {
                    store.setDelivery(peer.id, packet.reference, Delivery.SENT)
                    refreshMessages()
                }
                Kind.DELIVERED -> {
                    pendingMessages.remove(packet.reference)
                    store.setDelivery(peer.id, packet.reference, Delivery.DELIVERED)
                    refreshContacts()
                    refreshMessages()
                }
                Kind.PING -> send(Packet(Kind.PONG))
                Kind.PONG, Kind.HELLO -> Unit
            }
        }
    }

    private fun send(packet: Packet) {
        link?.let { transport?.send(it, packet) }
    }

    private fun closeTransport() {
        group = null
        mutable.value = mutable.value.copy(directGroupActive = false)
        transport?.close()
        transport = null
        markDisconnected()
    }

    private fun markDisconnected() {
        val peer = state.value.connected
        link = null
        mutable.value = mutable.value.copy(connected = null)
        if (peer != null) useStore {
            pendingMessages.keys.forEach { store.setDelivery(peer.id, it, Delivery.FAILED) }
            refreshMessages()
        }
        pendingMessages.clear()
    }

    private fun clearSelection() {
        expectedPeer = null
        connectionDeadline = 0
        mutable.value = mutable.value.copy(connecting = null)
    }

    private fun refreshConnection() {
        val now = SystemClock.elapsedRealtime()
        val peer = state.value.connected
        if (connectionDeadline != 0L && now >= connectionDeadline) {
            disconnect()
            notice("Connection timed out. Select the device to try again.")
        }
        if (peer != null) {
            if (now - lastHeartbeat >= 5000) {
                lastHeartbeat = now
                send(Packet(Kind.PING))
            }
            val expired = pendingMessages.filterValues { it <= now }.keys
            if (expired.isNotEmpty()) useStore {
                expired.forEach { store.setDelivery(peer.id, it, Delivery.FAILED) }
                pendingMessages.keys.removeAll(expired)
                refreshMessages()
            }
        } else if (state.value.scanning && expectedPeer == null && group == null && now - lastDiscovery >= 18_000) {
            lastDiscovery = now
            try {
                wifi.discover()
            } catch (_: SecurityException) {
                stopDiscovery()
                notice("Nearby permissions changed. Allow access and restart discovery.")
            }
        }
        if (state.value.scanning) updateNearby()
        mutable.value = mutable.value.copy(now = System.currentTimeMillis())
    }

    private fun updateNearby() {
        val now = SystemClock.elapsedRealtime()
        seen.values.removeAll { now - it > 30_000 }
        candidates.values.removeAll { now - it.seenAt > 48_000 }
        val nearby = candidates.values.map { NearbyPeer(it.peer, it.peer.id.take(16) in seen) }
            .sortedWith(compareByDescending<NearbyPeer> { it.bluetoothSeen }.thenBy { it.peer.name })
        val matched = candidates.keys.map { it.take(16) }.toSet()
        mutable.value = mutable.value.copy(nearby = nearby, bluetoothOnly = seen.keys.count { it !in matched })
    }

    private fun refreshContacts() {
        mutable.value = mutable.value.copy(contacts = store.contacts())
    }

    private fun refreshMessages() {
        mutable.value = mutable.value.copy(messages = state.value.openPeerId?.let(store::messages).orEmpty())
    }

    fun notice(message: String?) {
        mutable.value = mutable.value.copy(notice = message)
    }

    private inline fun useStore(action: () -> Unit): Boolean = try {
        action()
        true
    } catch (_: Exception) {
        notice("OfflineLink could not access its local data. Restart the app and try again.")
        false
    }

    override fun onCleared() {
        handler.removeCallbacksAndMessages(null)
        stopDiscovery()
        store.close()
    }
}
