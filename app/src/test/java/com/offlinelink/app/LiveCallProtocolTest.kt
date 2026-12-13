package com.offlinelink.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.UUID

class LiveCallProtocolTest {
    @Test
    fun existingWalkieSignalsKeepTheirWireValues() {
        val id = UUID.randomUUID()
        val kinds = listOf(VoiceKind.OFFER, VoiceKind.READY, VoiceKind.AUDIO, VoiceKind.END, VoiceKind.BUSY)
        for ((index, kind) in kinds.withIndex()) {
            val packed = VoiceFrame(kind, id, audio = ByteArray(voiceFrameSamples)).encode()
            assertEquals(index.toByte(), packed[1])
        }
    }

    @Test
    fun callOfferAcceptAndDeclineRoundTripAsDistinctSignals() {
        val id = UUID.randomUUID()
        for (kind in listOf(VoiceKind.CALL_OFFER, VoiceKind.CALL_ACCEPT, VoiceKind.CALL_DECLINE)) {
            val decoded = VoiceFrame.read(VoiceFrame(kind, id).encode())
            assertEquals(kind, decoded.kind)
            assertEquals(id, decoded.id)
        }
    }

    @Test
    fun audioSequenceSupportsFullLengthCallsWithinTheLimit() {
        val id = UUID.randomUUID()
        val audio = ByteArray(voiceFrameSamples) { it.toByte() }
        val frame = VoiceFrame(VoiceKind.AUDIO, id, maxCallFrames - 1, audio)
        val decoded = VoiceFrame.read(frame.encode())
        assertEquals(frame.sequence, decoded.sequence)
        assertArrayEquals(audio, decoded.audio)
        assertThrows(IllegalArgumentException::class.java) {
            VoiceFrame.read(frame.copy(sequence = maxCallFrames).encode())
        }
    }
}
