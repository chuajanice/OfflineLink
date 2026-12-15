package com.offlinelink.app

import android.os.Handler
import android.os.SystemClock
import java.util.UUID
import java.util.concurrent.Executors

internal enum class VoiceKind { OFFER, READY, AUDIO, END, BUSY, CALL_OFFER, CALL_ACCEPT, CALL_DECLINE, RECORD_OFFER, RECORD_CHUNK, RECORD_ACK }
internal enum class VoiceMode { WALKIE_TALKIE, LIVE_CALL }
internal enum class LiveCallPhase { OUTGOING, INCOMING, ACTIVE }
internal data class LiveCall(val peer: Peer, val phase: LiveCallPhase, val connectedAt: Long = 0L)

internal const val maxCallFrames = Int.MAX_VALUE
private const val transferRetryMs = 1500L
private const val maxTransferAttempts = 8
private const val callTimeout = 25_000L

// Status text is compared by the UI to derive walkie-talkie stages.
internal const val waitingStatus = "Waiting for the other phone…"
internal const val listeningPrefix = "Listening to "
internal const val talkingPrefix = "Talking to "
internal const val sendingStatus = "Sending voice recording…"
internal enum class CallResult { COMPLETED, MISSED, REJECTED, FAILED }
internal data class CallRecord(
    val id: String, val peer: Peer, val outgoing: Boolean, val startedAt: Long, val durationMillis: Long, val result: CallResult,
    val mode: VoiceMode = VoiceMode.WALKIE_TALKIE
)
internal data class VoiceFrame(val kind: VoiceKind, val id: UUID, val sequence: Int = 0, val audio: ByteArray = byteArrayOf(), val total: Int = 0) {
    fun encode(): ByteArray = encodeBytes {
        writeByte(2)
        writeByte(kind.ordinal)
        writeLong(id.mostSignificantBits)
        writeLong(id.leastSignificantBits)
        if (kind == VoiceKind.AUDIO) {
            writeInt(sequence)
            write(audio)
        } else if (kind == VoiceKind.RECORD_CHUNK) {
            writeInt(sequence)
            writeInt(total)
            write(audio)
        } else if (kind == VoiceKind.RECORD_ACK) {
            writeInt(sequence)
        }
    }

    companion object {
        fun read(bytes: ByteArray): VoiceFrame = decodeBytes(bytes) {
            require(readUnsignedByte() == 2)
            val kind = VoiceKind.entries[readUnsignedByte()]
            val id = UUID(readLong(), readLong())
            if (kind == VoiceKind.AUDIO) {
                val sequence = readInt()
                require(sequence in 0 until maxCallFrames)
                VoiceFrame(kind, id, sequence, ByteArray(voiceFrameSamples).also(::readFully))
            } else if (kind == VoiceKind.RECORD_CHUNK) {
                val offset = readInt()
                val total = readInt()
                require(total in 1..maxTalkFrames && offset in 0 until total && offset % framesPerVoiceChunk == 0)
                val bytes = ByteArray(minOf(framesPerVoiceChunk, total - offset) * voiceFrameSamples).also(::readFully)
                require(available() == 0)
                VoiceFrame(kind, id, offset, bytes, total)
            } else if (kind == VoiceKind.RECORD_ACK) {
                val next = readInt()
                require(next in 1..maxTalkFrames && available() == 0)
                VoiceFrame(kind, id, next)
            } else VoiceFrame(kind, id)
        }
    }
}

internal class Voice(
    private val handler: Handler,
    private val send: (String, VoiceFrame) -> Boolean,
    private val friend: (String) -> Boolean,
    private val incoming: (Peer) -> Unit,
    private val callChanged: (LiveCall?) -> Unit,
    private val changed: (String?, String?) -> Unit,
    private val record: (CallRecord) -> Unit
) {
    private var current: Session? = null
    private val speaker = Executors.newSingleThreadExecutor()
    private val draining = linkedMapOf<UUID, Session>()
    private val completedTransfers = LinkedHashMap<UUID, Pair<String, Int>>()
    private val handled = LinkedHashSet<UUID>()

    fun press(peer: Peer): Boolean {
        if (current != null || !friend(peer.id)) return false
        val session = Session(UUID.randomUUID(), peer, true, recording = true)
        if (!send(peer.id, VoiceFrame(VoiceKind.RECORD_OFFER, session.id))) return false
        current = session
        changed(peer.id, waitingStatus)
        return true
    }

    fun call(peer: Peer): Boolean {
        if (current != null || !friend(peer.id)) return false
        val session = Session(UUID.randomUUID(), peer, true, VoiceMode.LIVE_CALL)
        if (!send(peer.id, VoiceFrame(VoiceKind.CALL_OFFER, session.id))) return false
        current = session
        callChanged(LiveCall(peer, LiveCallPhase.OUTGOING))
        return true
    }

    fun answerCall() {
        val session = current?.takeIf { it.live && !it.outgoing && !it.ready } ?: return
        if (!friend(session.peer.id) || !send(session.peer.id, VoiceFrame(VoiceKind.CALL_ACCEPT, session.id))) {
            abort(CallResult.FAILED)
            return
        }
        startLiveAudio(session)
    }

    fun endCall(preserveIncoming: Boolean = false) {
        val session = current?.takeIf { it.live } ?: return
        if (!session.ready && !session.outgoing && preserveIncoming) return
        val kind = if (!session.ready && !session.outgoing) VoiceKind.CALL_DECLINE else VoiceKind.END
        send(session.peer.id, VoiceFrame(kind, session.id))
        finish(if (session.ready) CallResult.COMPLETED else CallResult.REJECTED)
    }

    fun release() {
        val session = current?.takeIf { it.outgoing && !it.live && it.transfer == null } ?: return
        stopCapture(session)
        val frames = synchronized(session.pending) { session.pending.toList().also { session.pending.clear() } }
        if (frames.isEmpty()) {
            send(session.peer.id, VoiceFrame(VoiceKind.END, session.id))
            finish(CallResult.FAILED, log = false)
            return
        }
        session.transfer = frames
        changed(session.peer.id, sendingStatus)
        sendRecordingChunk(session)
    }

    private fun sendRecordingChunk(session: Session) {
        val frames = session.transfer ?: return
        if (session.attempts >= maxTransferAttempts) {
            abort(CallResult.FAILED)
            return
        }
        val end = minOf(frames.size, session.sentFrames + framesPerVoiceChunk)
        val bytes = ByteArray((end - session.sentFrames) * voiceFrameSamples)
        for (i in session.sentFrames until end) {
            frames[i].copyInto(bytes, (i - session.sentFrames) * voiceFrameSamples)
        }
        session.attempts++
        session.retryAt = SystemClock.elapsedRealtime() + transferRetryMs
        send(session.peer.id, VoiceFrame(VoiceKind.RECORD_CHUNK, session.id, session.sentFrames, bytes, frames.size))
    }

    private fun receiveRecordingChunk(peer: Peer, frame: VoiceFrame, session: Session?) {
        val completed = completedTransfers[frame.id]
        if (completed?.first == peer.id && completed.second == frame.total) {
            send(peer.id, VoiceFrame(VoiceKind.RECORD_ACK, frame.id, completed.second))
            return
        }
        val receiving = session?.takeIf { it.id == frame.id && it.peer.id == peer.id && it.recording && !it.outgoing }
            ?: return
        if (!receiving.assembly.accept(frame.sequence, frame.total, frame.audio)) return
        val next = receiving.assembly.next
        receiving.lastAudio = SystemClock.elapsedRealtime()
        send(peer.id, VoiceFrame(VoiceKind.RECORD_ACK, frame.id, next))
        if (receiving.assembly.complete) {
            completedTransfers[frame.id] = peer.id to next
            if (completedTransfers.size > 32) completedTransfers.remove(completedTransfers.keys.first())
            receiving.receivedFrames = next
            startSpeaker(receiving, receiving.assembly.recording())
            drainPlayback(receiving)
        }
    }

    fun receive(peer: Peer, frame: VoiceFrame) {
        if (!friend(peer.id)) return
        val session = current
        if (frame.kind == VoiceKind.RECORD_CHUNK) {
            receiveRecordingChunk(peer, frame, session)
            return
        }
        if (frame.kind == VoiceKind.RECORD_ACK) {
            val outgoing = session?.takeIf { it.id == frame.id && it.peer.id == peer.id && it.outgoing } ?: return
            val frames = outgoing.transfer ?: return
            if (frame.sequence != minOf(frames.size, outgoing.sentFrames + framesPerVoiceChunk)) return
            outgoing.sentFrames = frame.sequence
            outgoing.attempts = 0
            if (outgoing.sentFrames == frames.size) finish(CallResult.COMPLETED) else sendRecordingChunk(outgoing)
            return
        }
        if (frame.kind == VoiceKind.CALL_OFFER) {
            if (!rememberOffer(frame.id)) return
            if (session != null) {
                send(peer.id, VoiceFrame(VoiceKind.BUSY, frame.id))
                return
            }
            current = Session(frame.id, peer, false, VoiceMode.LIVE_CALL)
            callChanged(LiveCall(peer, LiveCallPhase.INCOMING))
            return
        }
        if (frame.kind == VoiceKind.OFFER || frame.kind == VoiceKind.RECORD_OFFER) {
            if (!rememberOffer(frame.id)) return
            if (session != null) {
                if (session.live || !session.outgoing || session.ready || session.peer.id != peer.id || session.id < frame.id) {
                    send(peer.id, VoiceFrame(VoiceKind.BUSY, frame.id))
                    record(CallRecord(frame.id.toString(), peer, false, System.currentTimeMillis(), 0, CallResult.REJECTED))
                    return
                }
                finish(CallResult.REJECTED)
            }
            val receiving = Session(frame.id, peer, false, recording = frame.kind == VoiceKind.RECORD_OFFER)
            current = receiving
            if (!receiving.recording) startSpeaker(receiving)
            if (!send(peer.id, VoiceFrame(VoiceKind.READY, frame.id))) {
                finish(CallResult.FAILED)
                return
            }
            incoming(peer)
            changed(peer.id, "$listeningPrefix${peer.name}")
            return
        }
        if (frame.kind == VoiceKind.AUDIO) {
            val receiving = session?.takeIf { it.id == frame.id && if (it.live) it.ready else !it.outgoing }
                ?: draining[frame.id]
            if (receiving?.peer?.id == peer.id && receiving.playback?.offer(frame.sequence, frame.audio) == true) {
                receiving.lastAudio = SystemClock.elapsedRealtime()
                receiving.receivedFrames++
            }
            return
        }
        if (session == null || session.id != frame.id || session.peer.id != peer.id) return
        if (session.live) {
            when (frame.kind) {
                VoiceKind.CALL_ACCEPT -> if (session.outgoing && !session.ready) startLiveAudio(session)
                VoiceKind.CALL_DECLINE, VoiceKind.BUSY -> if (!session.ready) finish(CallResult.REJECTED)
                VoiceKind.END -> finish(if (session.ready) CallResult.COMPLETED else CallResult.MISSED)
                else -> Unit
            }
            return
        }
        when (frame.kind) {
            VoiceKind.READY -> if (session.outgoing && !session.ready) startMicrophone(session)
            VoiceKind.END -> if (session.outgoing || session.recording) finish(CallResult.FAILED, log = !session.recording) else drainPlayback(session)
            VoiceKind.BUSY -> if (session.outgoing) finish(CallResult.REJECTED)
            else -> Unit
        }
    }

    private fun rememberOffer(id: UUID): Boolean {
        if (!handled.add(id)) return false
        if (handled.size > 256) handled.remove(handled.first())
        return true
    }

    private fun startLiveAudio(session: Session) {
        draining.values.forEach { it.playback?.close() }
        startSpeaker(session)
        startMicrophone(session)
    }

    private fun startSpeaker(session: Session, recording: List<ByteArray>? = null) {
        session.playback = VoicePlayback(speaker, session.live, recording) { played ->
            handler.post {
                if (!played && current === session) abort(CallResult.FAILED)
                else if (draining.remove(session.id) != null && session.receivedFrames > 0) {
                    log(session, if (played) CallResult.COMPLETED else CallResult.FAILED)
                }
            }
        }
    }

    fun tick() {
        val session = current ?: return
        val time = SystemClock.elapsedRealtime()
        if (session.live) {
            if (!session.ready && time - session.started >= callTimeout) abort(CallResult.MISSED)
            else if (session.ready && (time - session.lastAudio >= 6500 || time - session.lastCapture >= 6500)) abort(CallResult.FAILED)
            return
        }
        if (session.transfer != null) {
            if (time >= session.retryAt) sendRecordingChunk(session)
            return
        }
        if (session.recording && !session.outgoing) {
            // Allow up to a full minute to record before the first chunk is sent.
            val timeout = if (session.assembly.next == 0) 75_000 else 15_000
            if (time - session.lastAudio > timeout) abort(CallResult.FAILED, log = false)
            return
        }
        if (time - session.started > 60_000) {
            if (session.outgoing) release() else abort(CallResult.FAILED)
        } else if (session.outgoing && ((!session.ready && time - session.started > 6000) ||
                (session.ready && time - (if (session.recording) session.lastCapture else session.lastAudio) > 3500))) {
            abort(CallResult.FAILED)
        } else if (!session.outgoing && time - session.lastAudio > 6500) {
            abort(if (session.receivedFrames == 0) CallResult.MISSED else CallResult.FAILED)
        }
    }

    fun routeChanged(reachable: Set<String>) {
        val session = current ?: return
        if (session.peer.id !in reachable && !session.recording) abort(CallResult.FAILED)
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
            synchronized(session.pending) { session.capturing = true }
            session.capture = VoiceCapture({ audio ->
                val shouldPost = synchronized(session.pending) {
                    if (!session.capturing) false
                    else if (session.recording) {
                        session.lastCapture = SystemClock.elapsedRealtime()
                        if (session.pending.size < maxTalkFrames) session.pending.addLast(audio)
                        false
                    } else {
                        if (session.pending.size >= 24) session.pending.removeFirst()
                        session.pending.addLast(audio)
                        session.pending.size == 1
                    }
                }
                if (shouldPost) handler.post { if (current === session) drainCapture(session) }
            }, { handler.post { if (current === session) abort(CallResult.FAILED) } })
            session.ready = true
            session.lastAudio = SystemClock.elapsedRealtime()
            session.lastCapture = session.lastAudio
            session.connectedAt = session.lastAudio
            if (session.live) callChanged(LiveCall(session.peer, LiveCallPhase.ACTIVE, session.connectedAt))
            else changed(session.peer.id, "$talkingPrefix${session.peer.name}")
        } catch (_: Exception) {
            abort(CallResult.FAILED)
        }
    }

    private fun abort(result: CallResult, log: Boolean = true) {
        current?.let { send(it.peer.id, VoiceFrame(VoiceKind.END, it.id)) }
        finish(result, log)
    }

    private fun stopCapture(session: Session) {
        synchronized(session.pending) { session.capturing = false }
        session.capture?.close()
        session.capture = null
    }

    private fun drainCapture(session: Session) {
        val frames = synchronized(session.pending) { session.pending.toList().also { session.pending.clear() } }
        for (audio in frames) {
            if (session.sequence >= (if (session.live) maxCallFrames else maxTalkFrames)) return
            session.lastCapture = SystemClock.elapsedRealtime()
            if (!session.live) session.lastAudio = session.lastCapture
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
            if (oldest.receivedFrames > 0) log(oldest, CallResult.FAILED)
        }
        draining[session.id] = session
        session.playback?.drain()
    }

    private fun finish(result: CallResult, log: Boolean = true) {
        val completed = current ?: return
        current = null
        stopCapture(completed)
        completed.playback?.close()
        if (completed.live) callChanged(null) else changed(null, null)
        if (log) log(completed, result)
    }

    private fun log(session: Session, result: CallResult) {
        val duration = if (session.live) {
            if (session.ready) SystemClock.elapsedRealtime() - session.connectedAt else 0L
        } else {
            (if (session.outgoing) session.sentFrames else session.receivedFrames) * 20L
        }
        record(CallRecord(session.id.toString(), session.peer, session.outgoing, session.wall,
            duration, result, session.mode))
    }

    private class Session(
        val id: UUID, val peer: Peer, val outgoing: Boolean, val mode: VoiceMode = VoiceMode.WALKIE_TALKIE,
        val recording: Boolean = false
    ) {
        val live get() = mode == VoiceMode.LIVE_CALL
        val started = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        var lastAudio = started
        @Volatile var lastCapture = started
        var connectedAt = 0L
        var receivedFrames = 0
        var sequence = 0
        var sentFrames = 0
        val pending = ArrayDeque<ByteArray>()
        val assembly = VoiceAssembly()
        var capturing = false
        var transfer: List<ByteArray>? = null
        var attempts = 0
        var retryAt = 0L
        var ready = false
        var capture: VoiceCapture? = null
        var playback: VoicePlayback? = null
    }
}
