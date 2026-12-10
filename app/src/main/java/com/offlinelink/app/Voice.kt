package com.offlinelink.app

import android.os.Handler
import android.os.SystemClock
import java.util.UUID
import java.util.concurrent.Executors

internal enum class VoiceKind { OFFER, READY, AUDIO, END, BUSY }
internal enum class CallResult { COMPLETED, MISSED, REJECTED, FAILED }
internal data class CallRecord(
    val id: String, val peer: Peer, val outgoing: Boolean, val startedAt: Long, val durationMillis: Long, val result: CallResult
)
internal data class VoiceFrame(val kind: VoiceKind, val id: UUID, val sequence: Int = 0, val audio: ByteArray = byteArrayOf()) {
    fun encode(): ByteArray = encodeBytes {
        writeByte(2)
        writeByte(kind.ordinal)
        writeLong(id.mostSignificantBits)
        writeLong(id.leastSignificantBits)
        if (kind == VoiceKind.AUDIO) {
            writeInt(sequence)
            write(audio)
        }
    }

    companion object {
        fun read(bytes: ByteArray): VoiceFrame = decodeBytes(bytes) {
            require(readUnsignedByte() == 2)
            val kind = VoiceKind.entries[readUnsignedByte()]
            val id = UUID(readLong(), readLong())
            if (kind == VoiceKind.AUDIO) {
                val sequence = readInt()
                require(sequence in 0..3000)
                VoiceFrame(kind, id, sequence, ByteArray(voiceFrameSamples).also(::readFully))
            } else VoiceFrame(kind, id)
        }
    }
}

internal class Voice(
    private val handler: Handler,
    private val send: (String, VoiceFrame) -> Boolean,
    private val friend: (String) -> Boolean,
    private val incoming: (Peer) -> Unit,
    private val changed: (String?, String?) -> Unit,
    private val record: (CallRecord) -> Unit
) {
    private var current: Session? = null
    private val speaker = Executors.newSingleThreadExecutor()
    private val draining = linkedMapOf<UUID, Session>()
    private val handled = LinkedHashSet<UUID>()

    fun press(peer: Peer): Boolean {
        if (current != null || !friend(peer.id)) return false
        val session = Session(UUID.randomUUID(), peer, true)
        if (!send(peer.id, VoiceFrame(VoiceKind.OFFER, session.id))) return false
        current = session
        changed(peer.id, "Waiting for the other phone…")
        return true
    }

    fun release() {
        current?.takeIf { it.outgoing }?.let { session ->
            session.capture?.close()
            drainCapture(session)
            val ended = send(session.peer.id, VoiceFrame(VoiceKind.END, session.id))
            val result = if (ended && session.sentFrames > 0) CallResult.COMPLETED else CallResult.FAILED
            finish(result, log = session.sequence > 0)
        }
    }

    fun receive(peer: Peer, frame: VoiceFrame) {
        if (!friend(peer.id)) return
        val session = current
        if (frame.kind == VoiceKind.OFFER) {
            if (frame.id in handled) return
            handled.add(frame.id)
            if (handled.size > 256) handled.remove(handled.first())
            if (session != null) {
                if (!session.outgoing || session.ready || session.peer.id != peer.id || session.id < frame.id) {
                    send(peer.id, VoiceFrame(VoiceKind.BUSY, frame.id))
                    record(CallRecord(frame.id.toString(), peer, false, System.currentTimeMillis(), 0, CallResult.REJECTED))
                    return
                }
                finish(CallResult.REJECTED)
            }
            val receiving = Session(frame.id, peer, false)
            current = receiving
            receiving.playback = VoicePlayback(speaker) { played ->
                handler.post {
                    if (!played && current === receiving) abort(CallResult.FAILED)
                    else if (draining.remove(receiving.id) != null && receiving.sequence > 0) {
                        log(receiving, if (played) CallResult.COMPLETED else CallResult.FAILED)
                    }
                }
            }
            if (!send(peer.id, VoiceFrame(VoiceKind.READY, frame.id))) {
                finish(CallResult.FAILED)
                return
            }
            incoming(peer)
            changed(peer.id, "Listening to ${peer.name}")
            return
        }
        if (frame.kind == VoiceKind.AUDIO) {
            val receiving = session?.takeIf { !it.outgoing && it.id == frame.id } ?: draining[frame.id]
            if (receiving?.peer?.id == peer.id && receiving.playback?.offer(frame.sequence, frame.audio) == true) {
                receiving.lastAudio = SystemClock.elapsedRealtime()
                receiving.sequence++
            }
            return
        }
        if (session == null || session.id != frame.id || session.peer.id != peer.id) return
        when (frame.kind) {
            VoiceKind.READY -> if (session.outgoing && !session.ready) startMicrophone(session)
            VoiceKind.END -> if (session.outgoing) finish(CallResult.FAILED) else drainPlayback(session)
            VoiceKind.AUDIO -> Unit
            VoiceKind.BUSY -> if (session.outgoing) finish(CallResult.REJECTED)
            VoiceKind.OFFER -> Unit
        }
    }

    fun tick() {
        val session = current ?: return
        val time = SystemClock.elapsedRealtime()
        if (time - session.started > 60_000) {
            if (session.outgoing) release() else abort(CallResult.FAILED)
        } else if (session.outgoing && ((!session.ready && time - session.started > 6000) ||
                (session.ready && time - session.lastAudio > 3500))) {
            abort(CallResult.FAILED)
        } else if (!session.outgoing && time - session.lastAudio > 6500) {
            abort(if (session.sequence == 0) CallResult.MISSED else CallResult.FAILED)
        }
    }

    fun revoke(peerId: String) {
        if (current?.peer?.id == peerId) abort(CallResult.FAILED)
        draining.values.filter { it.peer.id == peerId }.forEach { it.playback?.close() }
    }

    fun stop() {
        if (current != null) abort(CallResult.FAILED)
        draining.values.forEach { it.playback?.close() }
    }

    private fun startMicrophone(session: Session) {
        try {
            session.capture = VoiceCapture({ audio ->
                val shouldPost = synchronized(session.pending) {
                    if (session.pending.size >= 24) session.pending.removeFirst()
                    session.pending.addLast(audio)
                    session.pending.size == 1
                }
                if (shouldPost) handler.post { if (current === session) drainCapture(session) }
            }, { handler.post { if (current === session) abort(CallResult.FAILED) } })
            session.ready = true
            session.lastAudio = SystemClock.elapsedRealtime()
            changed(session.peer.id, "Talking to ${session.peer.name}")
        } catch (_: Exception) {
            abort(CallResult.FAILED)
        }
    }

    private fun abort(result: CallResult) {
        current?.let { send(it.peer.id, VoiceFrame(VoiceKind.END, it.id)) }
        finish(result)
    }

    private fun drainCapture(session: Session) {
        val frames = synchronized(session.pending) { session.pending.toList().also { session.pending.clear() } }
        for (audio in frames) {
            if (session.sequence >= 3000) return
            session.lastAudio = SystemClock.elapsedRealtime()
            if (send(session.peer.id, VoiceFrame(VoiceKind.AUDIO, session.id, session.sequence++, audio))) {
                session.sentFrames++
            }
        }
    }

    private fun drainPlayback(session: Session) {
        current = null
        changed(null, null)
        if (draining.size >= 4) {
            val oldest = draining.values.first()
            draining.remove(oldest.id)
            oldest.playback?.close()
            if (oldest.sequence > 0) log(oldest, CallResult.FAILED)
        }
        draining[session.id] = session
        session.playback?.drain()
    }

    private fun finish(result: CallResult, log: Boolean = true) {
        val completed = current ?: return
        current = null
        completed.capture?.close()
        completed.playback?.close()
        changed(null, null)
        if (log) log(completed, result)
    }

    private fun log(session: Session, result: CallResult) {
        val frames = if (session.outgoing) session.sentFrames else session.sequence
        record(CallRecord(session.id.toString(), session.peer, session.outgoing, session.wall,
            frames * 20L, result))
    }

    private class Session(val id: UUID, val peer: Peer, val outgoing: Boolean) {
        val started = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        var lastAudio = started
        var sequence = 0
        var sentFrames = 0
        val pending = ArrayDeque<ByteArray>()
        var ready = false
        var capture: VoiceCapture? = null
        var playback: VoicePlayback? = null
    }
}
