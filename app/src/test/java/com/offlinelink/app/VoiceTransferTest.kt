package com.offlinelink.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class VoiceTransferTest {
    @Test
    fun recordingCompletesOnlyAfterInOrderChunksAndRetryDoesNotDuplicateAudio() {
        val assembly = VoiceAssembly()
        val first = ByteArray(framesPerVoiceChunk * voiceFrameSamples) { 11 }
        val last = ByteArray(voiceFrameSamples) { 22 }
        val total = framesPerVoiceChunk + 1
        assertFalse(assembly.accept(framesPerVoiceChunk, total, last))
        assertTrue(assembly.accept(0, total, first))
        assertFalse(assembly.complete)
        assertTrue(assembly.accept(0, total, first))
        assertEquals(framesPerVoiceChunk, assembly.next)
        assertFalse(assembly.accept(framesPerVoiceChunk, total, last.copyOf(12)))
        assertTrue(assembly.accept(framesPerVoiceChunk, total, last))
        assertTrue(assembly.complete)
        assertEquals(total, assembly.recording().size)
        assertArrayEquals(last, assembly.recording().last())
    }

    @Test
    fun codecRepresentsRecordingChunksAndAcknowledgments() {
        val id = UUID.randomUUID()
        val audio = ByteArray(voiceFrameSamples) { 31 }
        val frame = VoiceFrame(VoiceKind.RECORD_CHUNK, id, framesPerVoiceChunk, audio, framesPerVoiceChunk + 1)
        val decoded = VoiceFrame.read(frame.encode())
        assertEquals(frame.id, decoded.id)
        assertEquals(frame.sequence, decoded.sequence)
        assertEquals(frame.total, decoded.total)
        assertArrayEquals(audio, decoded.audio)
        assertThrows(Exception::class.java) { VoiceFrame.read(frame.encode().copyOf(frame.encode().size - 1)) }
        val ack = VoiceFrame(VoiceKind.RECORD_ACK, id, frame.total)
        assertEquals(frame.total, VoiceFrame.read(ack.encode()).sequence)
    }

    @Test
    fun quietAudioIsAmplifiedAndLoudAudioDoesNotOverflow() {
        assertEquals(2500, boostPlayback(shortArrayOf(1000))[0].toInt())
        assertEquals(-32768, boostPlayback(shortArrayOf(Short.MIN_VALUE))[0].toInt())
    }
}
