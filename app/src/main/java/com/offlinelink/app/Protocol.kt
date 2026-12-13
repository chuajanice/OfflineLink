package com.offlinelink.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID

internal const val maxMessageLength = 2000
internal const val inactivityMillis = 5 * 60 * 1000L
internal val deviceIdPattern = Regex("[0-9a-f]{64}")

internal data class Profile(val id: String, val name: String, val registeredAt: Long)
internal data class Peer(val id: String, val name: String)
internal data class ConversationSummary(val peer: Peer, val preview: String, val outgoing: Boolean, val createdAt: Long)
internal enum class Relationship { INCOMING, OUTGOING, FRIEND, DECLINED, REMOVED }
internal enum class Delivery { SENDING, SENT, DELIVERED, FAILED }
internal data class Contact(val peer: Peer, val relationship: Relationship, val lastActivity: Long)
internal data class Message(
    val id: String,
    val peerId: String,
    val outgoing: Boolean,
    val body: String,
    val createdAt: Long,
    val delivery: Delivery
)

internal fun validUsername(name: String): Boolean = name.isNotBlank() && name.length <= 32 &&
    name.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }

internal enum class Kind { HELLO, REQUEST, ACCEPT, DECLINE, REMOVE, CONTROL_ACK, TEXT, RECEIVED, DELIVERED, PING, PONG }

internal data class Packet(val kind: Kind, val reference: String = "", val body: String = "") {
    fun validate() {
        require(body.length <= maxMessageLength)
        when (kind) {
            Kind.HELLO -> require(reference.isEmpty() && validUsername(body))
            Kind.TEXT -> {
                require(validReference())
                require(body.isNotBlank())
            }
            Kind.REQUEST, Kind.ACCEPT, Kind.DECLINE, Kind.REMOVE, Kind.CONTROL_ACK,
            Kind.RECEIVED, Kind.DELIVERED -> require(validReference() && body.isEmpty())
            else -> require(reference.isEmpty() && body.isEmpty())
        }
    }

    private fun validReference(): Boolean = reference.length == 36 &&
        runCatching { UUID.fromString(reference).toString() == reference }.getOrDefault(false)
}

internal object Protocol {
    fun write(output: DataOutputStream, packet: Packet) {
        packet.validate()
        output.writeUTF(packet.kind.name)
        output.writeUTF(packet.reference)
        output.writeUTF(packet.body)
        output.flush()
    }

    fun read(input: DataInputStream): Packet {
        try {
            return Packet(Kind.valueOf(input.readUTF()), input.readUTF(), input.readUTF()).apply { validate() }
        } catch (error: IllegalArgumentException) {
            throw IOException("Invalid OfflineLink packet", error)
        }
    }
}
