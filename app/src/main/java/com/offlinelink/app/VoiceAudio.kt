package com.offlinelink.app

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val voiceFrameSamples = 160
private const val sampleRate = 8000

internal object MuLaw {
    fun encode(samples: ShortArray): ByteArray = ByteArray(samples.size) { index ->
        val sample = samples[index].toInt()
        val sign = if (sample < 0) 0x80 else 0
        val magnitude = kotlin.math.abs(sample).coerceAtMost(32635) + 132
        val exponent = (24 - Integer.numberOfLeadingZeros(magnitude)).coerceIn(0, 7)
        val mantissa = (magnitude shr (exponent + 3)) and 15
        (sign or (exponent shl 4) or mantissa).inv().toByte()
    }

    fun decode(bytes: ByteArray): ShortArray = ShortArray(bytes.size) { index ->
        val value = bytes[index].toInt().inv() and 0xff
        val magnitude = (((value and 15) shl 3) + 132) shl ((value shr 4) and 7)
        (if ((value and 0x80) == 0) magnitude - 132 else 132 - magnitude).toShort()
    }
}

@SuppressLint("MissingPermission")
internal class VoiceCapture(onAudio: (ByteArray) -> Unit, onFailure: () -> Unit) : Closeable {
    private val stopped = AtomicBoolean()
    private val record: AudioRecord
    private val worker: Thread

    init {
        val minimum = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0)
        record = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, voiceFrameSamples * 4))
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED)
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        } catch (error: Exception) {
            record.release()
            throw error
        }
        worker = thread(name = "OfflineLink microphone") {
            val samples = ShortArray(voiceFrameSamples)
            try {
                while (!stopped.get()) {
                    var offset = 0
                    while (offset < samples.size && !stopped.get()) {
                        val count = record.read(samples, offset, samples.size - offset, AudioRecord.READ_BLOCKING)
                        check(count > 0)
                        offset += count
                    }
                    if (offset == samples.size && !stopped.get()) onAudio(MuLaw.encode(samples))
                }
            } catch (_: Exception) {
                if (!stopped.get()) onFailure()
            } finally {
                runCatching { record.stop() }
                record.release()
            }
        }
    }

    override fun close() {
        if (stopped.compareAndSet(false, true)) {
            runCatching { record.stop() }
            worker.interrupt()
        }
    }
}

internal fun boostPlayback(samples: ShortArray): ShortArray {
    val peak = samples.maxOfOrNull { abs(it.toInt()) } ?: 0
    if (peak == 0) return samples
    val gain = minOf(2.5, 30_000.0 / peak).coerceAtLeast(1.0)
    for (i in samples.indices) samples[i] = (samples[i] * gain).roundToInt().toShort()
    return samples
}

internal class VoicePlayback(
    executor: Executor,
    private val live: Boolean,
    recording: List<ByteArray>?,
    private val onFinished: (Boolean) -> Unit
) : Closeable {
    private val recordedFrames = recording?.iterator()
    private val guard = Object()
    private val buffer = VoiceBuffer()
    @Volatile private var stopped = false
    private var endingAt = Long.MAX_VALUE
    private var firstFrameAt = Long.MAX_VALUE

    init {
        executor.execute(::play)
    }

    private fun play() {
        var track: AudioTrack? = null
        var samplesWritten = 0L
        var succeeded = true
        try {
            var audio = nextFrame(starting = true) ?: return
            val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minimum > 0)
            val player = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(
                    if (live) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(minimum, voiceFrameSamples * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = player
            player.setStartThresholdInFrames(voiceFrameSamples)
            player.setVolume(AudioTrack.getMaxVolume())
            player.play()
            while (!stopped) {
                val samples = boostPlayback(MuLaw.decode(audio))
                var offset = 0
                var writeDeadline = now() + 500
                while (offset < samples.size && !stopped) {
                    val written = player.write(samples, offset, samples.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                    check(written >= 0)
                    if (written == 0) {
                        check(now() < writeDeadline) { "Audio output stopped accepting samples" }
                        Thread.sleep(5)
                        continue
                    }
                    offset += written
                    samplesWritten += written
                    writeDeadline = now() + 500
                }
                audio = nextFrame(starting = false) ?: break
            }
            if (!stopped) waitForPlayedSamples(player, samplesWritten)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            succeeded = false
        } catch (_: Exception) {
            succeeded = false
        } finally {
            track?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            onFinished(succeeded && !stopped)
        }
    }

    private fun waitForPlayedSamples(player: AudioTrack, written: Long) {
        val deadline = now() + player.bufferSizeInFrames * 1000L / sampleRate + 350
        while (!stopped && Integer.toUnsignedLong(player.playbackHeadPosition) < written) {
            check(now() < deadline) { "Audio output stopped advancing" }
            Thread.sleep(10)
        }
    }

    private fun nextFrame(starting: Boolean): ByteArray? = synchronized(guard) {
        recordedFrames?.let { return if (!stopped && it.hasNext()) it.next() else null }
        var gapUntil = Long.MAX_VALUE
        while (!stopped) {
            val time = now()
            val endReached = time >= endingAt
            if (buffer.size == 0) {
                if (endReached) return null
                gapUntil = Long.MAX_VALUE
                if (endingAt == Long.MAX_VALUE) guard.wait() else guard.wait((endingAt - time).coerceAtLeast(1))
                continue
            }
            if (starting && buffer.size < 6 && time < firstFrameAt + 120 && !endReached) {
                guard.wait((minOf(firstFrameAt + 120, endingAt) - time).coerceAtLeast(1))
                continue
            }
            if (gapUntil == Long.MAX_VALUE) gapUntil = time + 120
            buffer.poll(endReached || time >= gapUntil)?.let { return it }
            guard.wait((minOf(gapUntil, endingAt) - time).coerceAtLeast(1))
        }
        null
    }

    fun offer(sequence: Int, audio: ByteArray): Boolean = synchronized(guard) {
        if (stopped || now() >= endingAt || !buffer.offer(sequence, audio)) return false
        if (firstFrameAt == Long.MAX_VALUE) firstFrameAt = now()
        guard.notifyAll()
        true
    }

    fun drain() = synchronized(guard) {
        endingAt = minOf(endingAt, now() + 120)
        guard.notifyAll()
    }

    override fun close() {
        synchronized(guard) {
            stopped = true
            guard.notifyAll()
        }
    }

    private fun now(): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
}
