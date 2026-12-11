package com.offlinelink.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

internal data class LinkUi(
    val profile: Profile? = null,
    val bluetoothActive: Boolean = false,
    val reachable: Map<String, Reachable> = emptyMap(),
    val relay: Boolean = false,
    val pairedPhones: List<PairedPhone> = emptyList(),
    val bluetoothCount: Int = 0,
    val contacts: List<Contact> = emptyList(),
    val calls: List<CallRecord> = emptyList(),
    val voicePeer: String? = null,
    val voiceStatus: String? = null,
    val openPeerId: String? = null,
    val messages: List<Message> = emptyList(),
    val now: Long = System.currentTimeMillis(),
    val notice: String? = null
)

internal class OfflineLinkModel(private val application: Application) {
    private val handler = Handler(Looper.getMainLooper())
    private val store = LocalStore(application)
    private val settings = application.getSharedPreferences("connections", Context.MODE_PRIVATE)
    private val battery = application.getSystemService(BatteryManager::class.java)
    private val mutable = MutableStateFlow(LinkUi(relay = settings.getBoolean("relay", false)))
    val state = mutable.asStateFlow()
    private val pendingMessages = mutableMapOf<String, PendingMessage>()
    private val direct = mutableSetOf<StreamLink>()
    private var bluetooth: BluetoothLinks? = null
    private var bluetoothGeneration = 0
    private var mesh: Mesh? = null
    private var lastContactSync = 0L
    private var activityVisible = false

    private val voice = Voice(handler,
        send = { id, frame -> mesh?.send(id, frame.encode(), frame.kind == VoiceKind.AUDIO) == true },
        friend = { id -> state.value.contacts.any { it.peer.id == id && it.relationship == Relationship.FRIEND } },
        incoming = { if (!activityVisible) OfflineNotifications.event(application, 12, "Incoming voice from ${it.name}") },
        changed = { id, status -> mutable.value = mutable.value.copy(voicePeer = id, voiceStatus = status) },
        record = { call ->
            useStore {
                store.saveCall(call)
                mutable.value = mutable.value.copy(calls = store.calls())
            }
            if (call.outgoing && call.result != CallResult.COMPLETED) {
                notice(if (call.result == CallResult.REJECTED) "${call.peer.name} is busy." else "The voice session could not finish.")
            }
        })

    private val tick = object : Runnable {
        override fun run() {
            refreshConnection()
            handler.postDelayed(this, if (state.value.bluetoothActive || activityVisible) 1000 else 5000)
        }
    }

    init {
        useStore {
            store.failInterruptedMessages()
            mutable.value = mutable.value.copy(profile = store.profile(), calls = store.calls())
            refreshContacts()
        }
        handler.post(tick)
    }

    fun setActivityVisible(visible: Boolean) {
        activityVisible = visible
        if (!visible) voice.release()
        else refreshPairedPhones()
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

    fun startBluetooth() {
        val profile = state.value.profile ?: return
        if (state.value.bluetoothActive) return
        try {
            val generation = ++bluetoothGeneration
            val transport = BluetoothLinks(application, profile,
                onConnected = { link -> handler.post {
                    if (bluetoothGeneration == generation) addLink(link) else link.close()
                } },
                onFrame = { link, frame -> handler.post { if (link in direct) mesh?.receive(link, frame) } },
                onDisconnected = { link -> handler.post { removeLink(link) } },
                onDevicesChanged = { handler.post {
                    if (bluetoothGeneration == generation) refreshPairedPhones()
                } },
                onError = { message -> handler.post {
                    if (bluetoothGeneration == generation) notice(message)
                } },
                onUnavailable = { message -> handler.post {
                    if (bluetoothGeneration == generation) {
                        stopBluetooth()
                        notice(message)
                    }
                } })
            bluetooth = transport
            mesh = Mesh(profile, { battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }, ::onRoutes, ::onPayload)
                .also { it.relay = state.value.relay }
            mutable.value = mutable.value.copy(bluetoothActive = true)
            refreshPairedPhones()
            transport.start()
        } catch (_: SecurityException) {
            stopBluetooth()
            notice("Allow Nearby devices access to connect over Bluetooth.")
        } catch (_: Exception) {
            stopBluetooth()
            notice("OfflineLink could not start Bluetooth.")
        }
    }

    fun stopBluetooth() {
        voice.stop()
        bluetoothGeneration++
        bluetooth?.close()
        bluetooth = null
        direct.toList().forEach(::removeLink)
        failMessages()
        mesh = null
        mutable.value = mutable.value.copy(bluetoothActive = false, pairedPhones = emptyList())
    }

    fun setRelay(enabled: Boolean) {
        settings.edit().putBoolean("relay", enabled).apply()
        mutable.value = mutable.value.copy(relay = enabled)
        mesh?.relay = enabled
    }

    fun connectPaired(address: String) {
        bluetooth?.connect(address)
    }

    fun disconnectPaired(address: String) {
        bluetooth?.disconnect(address)
    }

    private fun refreshPairedPhones() {
        val phones = runCatching { bluetooth?.pairedPhones().orEmpty() }.getOrDefault(emptyList())
        mutable.value = mutable.value.copy(pairedPhones = phones)
    }

    private fun addLink(link: StreamLink) {
        if (mesh?.join(link) != true) {
            link.close()
            return
        }
        direct.add(link)
        mutable.value = mutable.value.copy(bluetoothCount = direct.size)
        notice("Bluetooth connected to ${link.peer.name}.")
    }

    private fun removeLink(link: StreamLink) {
        if (direct.remove(link)) {
            mesh?.leave(link)
            mutable.value = mutable.value.copy(bluetoothCount = direct.size)
        }
    }

    private fun onRoutes(reachable: Map<String, Reachable>) {
        val before = state.value.reachable
        mutable.value = mutable.value.copy(reachable = reachable)
        reachable.keys.filter { it !in before }.forEach(::syncContact)
        state.value.voicePeer?.takeIf { it !in reachable }?.let(voice::revoke)
    }

    private fun syncContact(id: String) = useStore {
        store.pendingContactActions(id).forEach { send(id, it) }
    }

    fun viewConversation(peerId: String?) {
        voice.release()
        useStore {
            mutable.value = mutable.value.copy(openPeerId = peerId)
            refreshMessages()
        }
    }

    fun pressTalk(id: String) {
        val peer = state.value.reachable[id]?.peer ?: return
        if (!activityVisible || application.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!voice.press(peer)) notice("Push-to-talk is unavailable while another voice session is active.")
    }

    fun releaseTalk() = voice.release()

    fun contactAction(kind: Kind, id: String) = useStore {
        val current = store.contact(id)
        val connected = state.value.reachable[id]?.peer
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
        if (kind == Kind.REMOVE) voice.revoke(id)
        if (connected != null) send(id, packet)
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
        if (body.isEmpty() || body.length > maxMessageLength || peerId !in state.value.reachable ||
            state.value.contacts.none { it.peer.id == peerId && it.relationship == Relationship.FRIEND }) return false
        return useStore {
            val id = UUID.randomUUID().toString()
            val packet = Packet(Kind.TEXT, id, body)
            store.saveMessage(Message(id, peerId, true, body, System.currentTimeMillis(), Delivery.SENDING))
            val now = SystemClock.elapsedRealtime()
            pendingMessages[id] = PendingMessage(peerId, packet, now + 15_000, now + 3500)
            send(peerId, packet)
            refreshMessages()
        }
    }

    private fun onPayload(peer: Peer, frame: MeshFrame.Mail, payload: ByteArray) {
        if (frame.destination != state.value.profile?.id) return
        when (payload.firstOrNull()?.toInt()) {
            1 -> {
                val packet = runCatching {
                    decodeBytes(payload) {
                        readUnsignedByte()
                        Protocol.read(this)
                    }
                }.getOrNull() ?: return
                onPacket(peer, packet)
            }
            2 -> runCatching { VoiceFrame.read(payload) }.getOrNull()?.let { voice.receive(peer, it) }
        }
    }

    private fun onPacket(peer: Peer, packet: Packet) {
        useStore {
            when (packet.kind) {
                Kind.REQUEST, Kind.ACCEPT, Kind.DECLINE, Kind.REMOVE -> {
                    store.receiveContactAction(peer, packet)
                    if (packet.kind == Kind.REMOVE) voice.revoke(peer.id)
                    send(peer.id, Packet(Kind.CONTROL_ACK, packet.reference))
                    refreshContacts()
                }
                Kind.CONTROL_ACK -> store.acknowledgeContactAction(peer.id, packet.reference)
                Kind.TEXT -> if (store.contact(peer.id)?.relationship == Relationship.FRIEND) {
                    send(peer.id, Packet(Kind.RECEIVED, packet.reference))
                    val inserted = store.saveMessage(Message(packet.reference, peer.id, false, packet.body, System.currentTimeMillis(), Delivery.DELIVERED))
                    send(peer.id, Packet(Kind.DELIVERED, packet.reference))
                    if (inserted && !activityVisible) OfflineNotifications.event(application, 11, "New message from ${peer.name}")
                    refreshContacts()
                    refreshMessages()
                }
                Kind.RECEIVED -> {
                    store.setDelivery(peer.id, packet.reference, Delivery.SENT)
                    refreshMessages()
                }
                Kind.DELIVERED -> {
                    if (pendingMessages[packet.reference]?.peerId == peer.id) pendingMessages.remove(packet.reference)
                    store.setDelivery(peer.id, packet.reference, Delivery.DELIVERED)
                    refreshContacts()
                    refreshMessages()
                }
                Kind.PING, Kind.PONG, Kind.HELLO -> Unit
            }
        }
    }

    private fun send(peerId: String, packet: Packet): Boolean = mesh?.send(peerId, encodeBytes {
        writeByte(1)
        Protocol.write(this, packet)
    }) == true

    private fun failMessages() {
        useStore {
            pendingMessages.forEach { (id, pending) -> store.setDelivery(pending.peerId, id, Delivery.FAILED) }
            refreshMessages()
        }
        pendingMessages.clear()
    }

    private fun refreshConnection() {
        val now = SystemClock.elapsedRealtime()
        mesh?.tick()
        voice.tick()
        if (state.value.bluetoothActive && now - lastContactSync >= 7500) {
            lastContactSync = now
            state.value.reachable.keys.forEach(::syncContact)
        }
        retryMessages(now)
        mutable.value = mutable.value.copy(now = System.currentTimeMillis())
    }

    private fun retryMessages(now: Long) {
        var changed = false
        val iterator = pendingMessages.iterator()
        while (iterator.hasNext()) {
            val (id, pending) = iterator.next()
            if (pending.deadline <= now) {
                useStore { store.setDelivery(pending.peerId, id, Delivery.FAILED) }
                iterator.remove()
                changed = true
            } else if (now >= pending.nextAttempt && pending.peerId in state.value.reachable) {
                pending.nextAttempt = now + 3500
                send(pending.peerId, pending.packet)
            }
        }
        if (changed) useStore(::refreshMessages)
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

    private data class PendingMessage(val peerId: String, val packet: Packet, val deadline: Long, var nextAttempt: Long)
}
