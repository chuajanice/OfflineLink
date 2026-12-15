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
    val automaticBluetooth: Boolean = true,
    val backgroundRunning: Boolean = false,
    val radioOn: Boolean = false,
    val bluetoothActive: Boolean = false,
    val hasPairedFriends: Boolean = false,
    val reachable: Map<String, Reachable> = emptyMap(),
    val relay: Boolean = true,
    val pairedPhones: List<PairedPhone> = emptyList(),
    val bluetoothCount: Int = 0,
    val contacts: List<Contact> = emptyList(),
    val calls: List<CallRecord> = emptyList(),
    val liveCall: LiveCall? = null,
    val activityVisible: Boolean = false,
    val conversations: List<ConversationSummary> = emptyList(),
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
    private val mutable = MutableStateFlow(LinkUi(
        automaticBluetooth = settings.getBoolean(automaticKey, true),
        relay = settings.getBoolean("relay", true)
    ))
    val state = mutable.asStateFlow()
    private val pendingMessages = mutableMapOf<String, PendingMessage>()
    private val direct = mutableMapOf<StreamLink, String>()
    private val reconnect = FriendReconnect()
    @Volatile private var friendDevices = emptyMap<String, String>()
    @Volatile private var pausedDevices = emptySet<String>()
    @Volatile private var devicesVisible = false
    private var listeningSince = 0L
    private var nextTransportStart = 0L
    private var nextAutoCheck = 0L
    private var bluetooth: BluetoothLinks? = null
    private var bluetoothGeneration = 0
    private var mesh: Mesh? = null
    private var lastContactSync = 0L
    @Volatile private var activityVisible = false
    var callMicrophone: ((Boolean) -> Boolean)? = null

    private val voice = Voice(handler,
        send = { id, frame -> mesh?.send(id, frame.encode(), frame.kind == VoiceKind.AUDIO) == true },
        friend = ::isFriend,
        incoming = { if (!activityVisible) OfflineNotifications.event(application, 12, "Incoming voice from ${it.name}") },
        callChanged = { call ->
            val previous = state.value.liveCall
            mutable.value = mutable.value.copy(liveCall = call)
            if (call == null) callMicrophone?.invoke(false)
            if (call == null && previous?.phase == LiveCallPhase.ACTIVE) notice("Call ended.")
            if (call?.phase == LiveCallPhase.INCOMING) {
                if (!activityVisible) OfflineNotifications.event(application, 13, "Voice call from ${call.peer.name}")
            } else if (previous?.phase == LiveCallPhase.INCOMING) {
                OfflineNotifications.cancelEvent(application, 13)
            }
        },
        changed = { id, status -> mutable.value = mutable.value.copy(voicePeer = id, voiceStatus = status) },
        record = { call ->
            useStore {
                store.saveCall(call)
                mutable.value = mutable.value.copy(calls = store.calls())
            }
            if (call.outgoing && call.mode == VoiceMode.WALKIE_TALKIE) {
                notice(when (call.result) {
                    CallResult.COMPLETED -> "Voice recording delivered."
                    CallResult.REJECTED -> "${call.peer.name} is busy."
                    else -> "The full voice recording could not be confirmed."
                })
            } else if (call.outgoing && call.mode == VoiceMode.LIVE_CALL) {
                when (call.result) {
                    CallResult.MISSED -> notice("No answer from ${call.peer.name}.")
                    CallResult.FAILED -> notice("The voice call could not continue.")
                    else -> Unit
                }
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
            refreshMessages()
        }
        handler.post(tick)
    }

    fun setActivityVisible(visible: Boolean) {
        activityVisible = visible
        mutable.value = mutable.value.copy(activityVisible = visible)
        if (!visible) voice.release() else refreshPairedPhones()
    }

    fun setDevicesVisible(visible: Boolean) {
        devicesVisible = visible
    }

    fun setAutomaticBluetooth(enabled: Boolean) {
        settings.edit().putBoolean(automaticKey, enabled).apply()
        mutable.value = mutable.value.copy(automaticBluetooth = enabled)
    }

    fun setBackgroundRunning(running: Boolean) {
        mutable.value = mutable.value.copy(backgroundRunning = running)
        if (running) startBluetooth() else stopBluetooth()
    }

    fun setRadioOn(enabled: Boolean) {
        if (enabled == state.value.radioOn) return
        mutable.value = mutable.value.copy(radioOn = enabled)
        nextTransportStart = 0
        if (!enabled) stopBluetooth()
        else if (state.value.backgroundRunning) startBluetooth()
    }

    private fun incomingPolicy(address: String): IncomingBluetoothPeer? {
        if (address in pausedDevices) return null
        val friend = friendDevices[address]
        return if (friend != null || (activityVisible && devicesVisible)) IncomingBluetoothPeer(friend) else null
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

    private fun startBluetooth() {
        val profile = state.value.profile ?: return
        if (state.value.bluetoothActive || !state.value.radioOn || !state.value.backgroundRunning) return
        nextTransportStart = SystemClock.elapsedRealtime() + 8000
        try {
            val generation = ++bluetoothGeneration
            val transport = BluetoothLinks(application, profile,
                onConnected = { link, address -> handler.post {
                    if (bluetoothGeneration == generation) addLink(link, address) else link.close()
                } },
                incomingPolicy = ::incomingPolicy,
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
            listeningSince = SystemClock.elapsedRealtime()
            nextAutoCheck = 0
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

    private fun stopBluetooth() {
        voice.stop()
        bluetoothGeneration++
        bluetooth?.close()
        bluetooth = null
        direct.keys.toList().forEach(::removeLink)
        reconnect.clear()
        pausedDevices = emptySet()
        failMessages()
        mesh = null
        mutable.value = mutable.value.copy(bluetoothActive = false, pairedPhones = emptyList(), hasPairedFriends = false)
    }

    fun setRelay(enabled: Boolean) {
        settings.edit().putBoolean("relay", enabled).apply()
        mutable.value = mutable.value.copy(relay = enabled)
        mesh?.relay = enabled
    }

    fun connectPaired(address: String) {
        pausedDevices = pausedDevices - address
        bluetooth?.connect(address, friendDevices[address])
    }

    fun disconnectPaired(address: String) {
        pausedDevices = pausedDevices + address
        bluetooth?.disconnect(address)
        updatePairedFriends()
    }

    private fun refreshPairedPhones() {
        val phones = runCatching { bluetooth?.pairedPhones().orEmpty() }.getOrDefault(emptyList())
        mutable.value = mutable.value.copy(pairedPhones = phones)
        updatePairedFriends()
    }

    private fun updatePairedFriends() {
        val active = state.value.pairedPhones.any { it.address in friendDevices && it.address !in pausedDevices }
        mutable.value = mutable.value.copy(hasPairedFriends = active)
    }

    private fun addLink(link: StreamLink, address: String) {
        if (mesh?.join(link) != true) {
            link.close()
            return
        }
        direct[link] = address
        reconnect.connected(address)
        pausedDevices = pausedDevices - address
        useStore(::refreshContacts)
        mutable.value = mutable.value.copy(bluetoothCount = direct.size)
        notice("Bluetooth connected to ${link.peer.name}.")
    }

    private fun removeLink(link: StreamLink) {
        if (direct.remove(link) != null) {
            mesh?.leave(link)
            mutable.value = mutable.value.copy(bluetoothCount = direct.size)
        }
    }

    private fun onRoutes(reachable: Map<String, Reachable>) {
        val before = state.value.reachable
        mutable.value = mutable.value.copy(reachable = reachable)
        reachable.keys.filter { it !in before }.forEach(::syncContact)
        voice.routeChanged(reachable.keys)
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

    fun startCall(peerId: String) {
        val peer = state.value.reachable[peerId]?.peer ?: return
        if (!canUseMicrophone() || !isFriend(peerId)) return
        if (state.value.liveCall != null || state.value.voicePeer != null) {
            notice("End the current voice session before starting a call.")
            return
        }
        if (!enableCallMicrophone()) return
        if (!voice.call(peer)) {
            callMicrophone?.invoke(false)
            notice("The friend could not be reached for this call.")
        }
    }

    fun answerCall() {
        val call = state.value.liveCall?.takeIf { it.phase == LiveCallPhase.INCOMING } ?: return
        if (canUseMicrophone() && isFriend(call.peer.id) && call.peer.id in state.value.reachable) {
            if (!enableCallMicrophone()) return
            viewConversation(call.peer.id)
            voice.answerCall()
        }
    }

    private fun enableCallMicrophone(): Boolean {
        if (callMicrophone?.invoke(true) == true) return true
        notice("Android could not start call audio. Keep OfflineLink visible and try again.")
        return false
    }

    fun endCall() = voice.endCall()

    private fun canUseMicrophone() =
        activityVisible && application.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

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
            !isFriend(peerId)) return false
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

    private fun isFriend(peerId: String): Boolean =
        state.value.contacts.any { it.peer.id == peerId && it.relationship.canCommunicate() }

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
                    val localId = state.value.profile?.id ?: return@useStore
                    store.receiveContactAction(localId, peer, packet)
                    if (packet.kind == Kind.REMOVE) voice.revoke(peer.id)
                    send(peer.id, Packet(Kind.CONTROL_ACK, packet.reference))
                    refreshContacts()
                }
                Kind.CONTROL_ACK -> store.acknowledgeContactAction(peer.id, packet.reference)
                Kind.TEXT -> if (isFriend(peer.id)) {
                    send(peer.id, Packet(Kind.RECEIVED, packet.reference))
                    val inserted = store.saveMessage(Message(packet.reference, peer.id, false, packet.body, System.currentTimeMillis(), Delivery.DELIVERED))
                    send(peer.id, Packet(Kind.DELIVERED, packet.reference))
                    if (inserted && state.value.radioOn && state.value.bluetoothActive) {
                        OfflineNotifications.message(application, peer)
                    }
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
        if (state.value.backgroundRunning && state.value.radioOn && !state.value.bluetoothActive &&
            now >= nextTransportStart) startBluetooth()
        if (state.value.bluetoothActive && now >= nextAutoCheck) {
            nextAutoCheck = now + 3500
            refreshPairedPhones()
            val snapshot = state.value
            val local = snapshot.profile
            if (local != null) reconnect.next(local.id, listeningSince, now, snapshot.pairedPhones,
                friendDevices, snapshot.reachable.keys, pausedDevices)?.let { phone ->
                bluetooth?.connect(phone.address, friendDevices[phone.address], quiet = true)
            }
        }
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
        val contacts = store.contacts()
        val accepted = contacts.filter { it.relationship == Relationship.FRIEND }.mapTo(mutableSetOf()) { it.peer.id }
        val existing = store.friendDevices()
        for ((link, address) in direct) {
            if (link.peer.id in accepted && existing[address] != link.peer.id) {
                store.rememberFriendDevice(address, link.peer.id)
            }
        }
        friendDevices = store.friendDevices()
        mutable.value = mutable.value.copy(contacts = contacts)
        updatePairedFriends()
    }

    private fun refreshMessages() {
        mutable.value = mutable.value.copy(
            messages = state.value.openPeerId?.let(store::messages).orEmpty(),
            conversations = store.conversations()
        )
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

    internal companion object {
        const val automaticKey = "automatic_bluetooth"
    }

    private data class PendingMessage(val peerId: String, val packet: Packet, val deadline: Long, var nextAttempt: Long)
}
