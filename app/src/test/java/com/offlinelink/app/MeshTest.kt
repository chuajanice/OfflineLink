package com.offlinelink.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MeshTest {
    @Test
    fun choosesLowerCostPathAndUsesAlternateAfterLinkLoss() {
        val graph = mapOf(
            "B" to Topology(true, listOf(Edge("D", 150))),
            "C" to Topology(true, listOf(Edge("D", 130))),
            "D" to Topology(false, listOf(Edge("B", 150), Edge("C", 130)))
        )
        val links = listOf(Edge("B", 300), Edge("C", 125))
        assertEquals(Route("C", 2, 255), Routing.compute("A", links, graph)["D"])
        assertEquals(Route("B", 2, 450), Routing.compute("A", links.take(1), graph)["D"])
        assertNull(Routing.compute("A", links, graph, maxDistance = 1)["D"])
    }

    @Test
    fun requiresRelayEnabledAndTwoSidedTrafficLinks() {
        val client = listOf(Edge("B", 125))
        val off = mapOf(
            "B" to Topology(false, listOf(Edge("C", 150))),
            "C" to Topology(false, listOf(Edge("B", 150)))
        )
        assertNotNull(Routing.compute("A", client, off)["B"])
        assertNull(Routing.compute("A", client, off)["C"])
        val on = off + ("B" to Topology(true, listOf(Edge("C", 150))))
        assertEquals(Route("B", 2, 275), Routing.compute("A", client, on)["C"])
        assertNull(Routing.compute("A", client, on + ("C" to Topology(false, emptyList())))["C"])
    }

    @Test
    fun twoEndpointsDecryptAcrossRelayAndRejectTamperedTraffic() {
        val a = Peer("a".repeat(64), "Sender")
        val b = Peer("b".repeat(64), "Relay")
        val c = Peer("c".repeat(64), "Receiver")
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val aKey = generator.generateKeyPair()
        val bKey = generator.generateKeyPair()
        val cKey = generator.generateKeyPair()
        val sender = MeshCrypto(Profile(a.id, a.name, 0), aKey)
        val relay = MeshCrypto(Profile(b.id, b.name, 0), bKey)
        val receiver = MeshCrypto(Profile(c.id, c.name, 0), cKey)
        val aNotice = NodeNotice(a, aKey.public.encoded, byteArrayOf(1), 0, Topology(false, emptyList()))
        val cNotice = NodeNotice(c, cKey.public.encoded, byteArrayOf(1), 0, Topology(false, emptyList()))
        val text = "Kumusta, relay!".toByteArray()
        val mail = MeshFrame.Mail(a.id, c.id, UUID.randomUUID(), 1L, 10L, maxHops, byteArrayOf())
        val encrypted = sender.encrypt(mail, cNotice, text)
        val bytes = ByteArrayOutputStream()
        MeshWire.write(DataOutputStream(bytes), mail.copy(content = encrypted))
        val decoded = MeshWire.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray()))) as MeshFrame.Mail
        val forwarded = decoded.copy(remaining = decoded.remaining - 1)
        assertArrayEquals(text, receiver.decrypt(forwarded, aNotice))
        assertNull(relay.decrypt(forwarded, aNotice))
        assertNull(receiver.decrypt(forwarded.copy(id = UUID.randomUUID()), aNotice))
        assertNull(receiver.decrypt(forwarded.copy(sequence = 2), aNotice))
        assertNull(receiver.decrypt(forwarded.copy(timestamp = 11), aNotice))
        val damaged = encrypted.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        assertNull(receiver.decrypt(forwarded.copy(content = damaged), aNotice))
    }

    @Test
    fun allowsNearbyReorderingAndRejectsDuplicatesAndOldSequences() {
        val window = ReplayWindow()
        assertTrue(window.accept(3))
        assertTrue(window.accept(1))
        assertFalse(window.accept(1))
        assertTrue(window.accept(5000))
        assertTrue(window.accept(4999))
        assertFalse(window.accept(3))
        assertFalse(window.accept(4999))
    }

    @Test
    fun voiceFramingPreservesSequenceAndCompandedSamples() {
        val original = ShortArray(voiceFrameSamples) { index -> (index * 400 - 31000).toShort() }
        val encoded = MuLaw.encode(original)
        val voice = VoiceFrame(VoiceKind.AUDIO, UUID.randomUUID(), 20, encoded)
        val decoded = VoiceFrame.read(voice.encode())
        assertEquals(voice.id, decoded.id)
        assertEquals(20, decoded.sequence)
        assertArrayEquals(encoded, decoded.audio)
        assertEquals(voiceFrameSamples, decoded.audio.size)
        val decodedPcm = MuLaw.decode(decoded.audio)
        assertEquals(original.size, decodedPcm.size)
        assertTrue(original.indices.all { kotlin.math.abs(original[it] - decodedPcm[it]) <= 600 })
    }
}
