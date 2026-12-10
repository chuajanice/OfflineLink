package com.offlinelink.app

import java.util.TreeMap

/** Called with the playback lock held. Waiting for a frame never advances its sequence. */
internal class VoiceBuffer {
    private val frames = TreeMap<Int, ByteArray>()
    private var next = 0
    val size get() = frames.size

    fun offer(sequence: Int, audio: ByteArray): Boolean {
        if (sequence < next || sequence in frames) return false
        if (frames.size >= 32) {
            if (sequence >= frames.lastKey()) return false
            frames.pollLastEntry()
        }
        frames[sequence] = audio
        return true
    }

    fun poll(skipGap: Boolean): ByteArray? {
        val first = frames.firstEntry() ?: return null
        if (first.key != next && !skipGap) return null
        next = first.key + 1
        frames.remove(first.key)
        return first.value
    }
}
