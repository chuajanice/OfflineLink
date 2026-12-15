package com.offlinelink.app

internal const val maxTalkFrames = 3_000
internal const val framesPerVoiceChunk = 20

/** One bounded, ordered transfer. All chunks must agree on the recording length. */
internal class VoiceAssembly {
    private var total = 0
    private val pending = ArrayList<ByteArray>()
    val next get() = pending.size
    val complete get() = total > 0 && next == total

    fun accept(offset: Int, frameCount: Int, bytes: ByteArray): Boolean {
        if (frameCount !in 1..maxTalkFrames || offset !in 0 until frameCount ||
            offset % framesPerVoiceChunk != 0 ||
            bytes.size != minOf(framesPerVoiceChunk, frameCount - offset) * voiceFrameSamples ||
            (total != 0 && frameCount != total) || offset > next) return false
        if (offset < next) return true // Re-acknowledge a chunk if its acknowledgment was lost.
        total = frameCount
        for (index in bytes.indices step voiceFrameSamples) {
            pending.add(bytes.copyOfRange(index, index + voiceFrameSamples))
        }
        return true
    }

    fun recording(): List<ByteArray> {
        check(complete)
        return pending.toList()
    }
}
