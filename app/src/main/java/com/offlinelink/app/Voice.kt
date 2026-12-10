package com.offlinelink.app

import android.os.Handler
import android.os.SystemClock
import java.util.UUID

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
    private var tail: VoicePlayback? = null
    private val handled = LinkedHashSet<UUID>()

    fun press(peer: Peer): Boolean {
        if (current != null || !friend(peer.id)) return false
        tail?.close()
        tail = null
        val session = Session(UUID.randomUUID(), peer, true)
        if (!send(peer.id, VoiceFrame(VoiceKind.OFFER, session.id))) return false
        current = session
        changed(peer.id, "Waiting for the other phone…")
        return true
    }

    fun release() {
        current?.takeIf { it.outgoing }?.let { session ->
            send(session.peer.id, VoiceFrame(VoiceKind.END, session.id))
            finish(if (session.ready && session.sequence > 0) CallResult.COMPLETED else CallResult.FAILED)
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
            tail?.close()
            tail = null
            val receiving = Session(frame.id, peer, false)
            current = receiving
            receiving.playback = VoicePlayback {
                handler.post {
                    if (current === receiving) abort(CallResult.FAILED)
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
        if (session == null || session.id != frame.id || session.peer.id != peer.id) return
        when (frame.kind) {
            VoiceKind.READY -> if (session.outgoing && !session.ready) startMicrophone(session)
            VoiceKind.AUDIO -> if (!session.outgoing) {
                session.lastAudio = SystemClock.elapsedRealtime()
                session.sequence++
                session.playback?.offer(frame.sequence, frame.audio)
            }
            VoiceKind.END -> finish(if (session.outgoing) CallResult.FAILED else if (session.sequence > 0) CallResult.COMPLETED else CallResult.MISSED)
            VoiceKind.BUSY -> if (session.outgoing) finish(CallResult.REJECTED)
            VoiceKind.OFFER -> Unit
        }
    }

    fun tick() {
        val session = current ?: return
        val time = SystemClock.elapsedRealtime()
        if (time - session.started > 60_000) {
            if (session.outgoing) release() else abort(CallResult.FAILED)
        } else if (session.outgoing && !session.ready && time - session.started > 6000) {
            abort(CallResult.FAILED)
        } else if (!session.outgoing && time - session.lastAudio > 6500) {
            abort(if (session.sequence == 0) CallResult.MISSED else CallResult.FAILED)
        }
    }

    fun revoke(peerId: String) {
        if (current?.peer?.id == peerId) abort(CallResult.FAILED)
    }

    fun stop() {
        if (current != null) abort(CallResult.FAILED)
        tail?.close()
        tail = null
    }

    private fun startMicrophone(session: Session) {
        try {
            session.capture = VoiceCapture({ audio ->
                handler.post {
                    if (current === session && session.sequence < 3000) {
                        send(session.peer.id, VoiceFrame(VoiceKind.AUDIO, session.id, session.sequence++, audio))
                    }
                }
            }, { handler.post { if (current === session) abort(CallResult.FAILED) } })
            session.ready = true
            changed(session.peer.id, "Talking to ${session.peer.name}")
        } catch (_: Exception) {
            abort(CallResult.FAILED)
        }
    }

    private fun abort(result: CallResult) {
        current?.let { send(it.peer.id, VoiceFrame(VoiceKind.END, it.id)) }
        finish(result)
    }

    private fun finish(result: CallResult) {
        val completed = current ?: return
        current = null
        completed.capture?.close()
        if (result == CallResult.COMPLETED && !completed.outgoing) {
            tail?.close()
            tail = completed.playback
            tail?.drain()
        } else {
            completed.playback?.close()
        }
        changed(null, null)
        record(CallRecord(completed.id.toString(), completed.peer, completed.outgoing, completed.wall,
            if (completed.sequence > 0) SystemClock.elapsedRealtime() - completed.started else 0, result))
    }

    private class Session(val id: UUID, val peer: Peer, val outgoing: Boolean) {
        val started = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        var lastAudio = started
        var sequence = 0
        var ready = false
        var capture: VoiceCapture? = null
        var playback: VoicePlayback? = null
    }
}
