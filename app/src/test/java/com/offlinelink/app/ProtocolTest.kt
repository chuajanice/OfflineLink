package com.offlinelink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

class ProtocolTest {
    private val reference = "b78b6932-d042-4c9c-a75f-1743eeb4d27f"

    @Test
    fun preservesUnicodeAndPacketBoundaries() {
        val packets = listOf(
            Packet(Kind.HELLO, body = "Janice"),
            Packet(Kind.REQUEST, reference),
            Packet(Kind.TEXT, reference, "Kumusta? 🎄\nMaayong gabii."),
            Packet(Kind.RECEIVED, reference),
            Packet(Kind.DELIVERED, reference),
            Packet(Kind.CONTROL_ACK, reference),
            Packet(Kind.PING)
        )
        val bytes = ByteArrayOutputStream()
        val output = DataOutputStream(bytes)
        packets.forEach { Protocol.write(output, it) }
        val input = DataInputStream(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(packets, List(packets.size) { Protocol.read(input) })
        assertEquals(-1, input.read())
    }

    @Test
    fun rejectsOversizedOrBlankTextAndInvalidDeliveryIds() {
        val output = DataOutputStream(ByteArrayOutputStream())
        assertThrows(IllegalArgumentException::class.java) {
            Protocol.write(output, Packet(Kind.TEXT, reference, "a".repeat(maxMessageLength + 1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Protocol.write(output, Packet(Kind.TEXT, reference, " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Protocol.write(output, Packet(Kind.DELIVERED, "1-1-1-1-1"))
        }
    }

    @Test
    fun rejectsInvalidControlPacketsFromTheWire() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeUTF("ACCEPT")
            writeUTF("")
            writeUTF("unexpected payload")
        }
        assertThrows(IOException::class.java) {
            Protocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        }
    }
}
