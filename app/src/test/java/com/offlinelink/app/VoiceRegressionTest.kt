package com.offlinelink.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceRegressionTest {
    @Test
    fun waitingForLateAudioDoesNotDiscardFutureFrames() {
        val buffer = VoiceBuffer()
        val first = byteArrayOf(42)
        val second = byteArrayOf(43)
        repeat(100) { assertNull(buffer.poll(skipGap = true)) }
        assertTrue(buffer.offer(1, second))
        assertNull(buffer.poll(skipGap = false))
        assertTrue(buffer.offer(0, first))
        assertArrayEquals(first, buffer.poll(skipGap = false))
        assertArrayEquals(second, buffer.poll(skipGap = false))
        assertFalse(buffer.offer(0, first))
    }

    @Test
    fun skipsAnUnrecoverableGapWithoutLosingTheLastFrame() {
        val buffer = VoiceBuffer()
        val final = byteArrayOf(44)
        assertTrue(buffer.offer(7, final))
        assertNull(buffer.poll(skipGap = false))
        assertArrayEquals(final, buffer.poll(skipGap = true))
        assertNull(buffer.poll(skipGap = true))
        assertFalse(buffer.offer(7, final))
        assertTrue(buffer.offer(8, final))
    }

    @Test
    fun groupsAlternatingBurstsByFriendWithoutCombiningLaterConversations() {
        val a = Peer("a", "Phone A")
        val b = Peer("b", "Phone B")
        val records = listOf(
            CallRecord("4", a, true, 70_000, 1000, CallResult.COMPLETED),
            CallRecord("3", a, false, 4000, 1000, CallResult.COMPLETED),
            CallRecord("2", b, true, 2000, 1000, CallResult.COMPLETED),
            CallRecord("1", a, true, 1000, 1000, CallResult.COMPLETED)
        )
        val groups = groupVoiceHistory(records)
        assertEquals(listOf("4", "2", "1"), groups.map { it.first.id })
        assertEquals(1, groups.last().sent)
        assertEquals(1, groups.last().received)
        assertEquals(2000L, groups.last().durationMillis)
    }
}
