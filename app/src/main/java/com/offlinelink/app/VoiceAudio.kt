package com.offlinelink.app

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.io.Closeable
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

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

internal class VoicePlayback(onFailure: () -> Unit) : Closeable {
    private val stopped = AtomicBoolean()
    private val buffer = TreeMap<Int, ByteArray>()
    @Volatile private var next = 0
    @Volatile private var ending = false
    private val worker = thread(name = "OfflineLink speaker") {
        var track: AudioTrack? = null
        try {
            val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minimum > 0)
            val player = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(minimum, voiceFrameSamples * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = player
            while (!stopped.get() && !ending && synchronized(buffer) { buffer.size < 3 }) Thread.sleep(10)
            if (stopped.get()) return@thread
            synchronized(buffer) { if (buffer.isNotEmpty()) next = buffer.firstKey() }
            player.play()
            val silence = ShortArray(voiceFrameSamples)
            var gaps = 0
            while (!stopped.get()) {
                val frame = synchronized(buffer) {
                    if (ending && buffer.isEmpty()) return@synchronized null
                    if (gaps >= 5 && buffer.isNotEmpty() && buffer.firstKey() > next) next = buffer.firstKey()
                    buffer.remove(next++)
                }
                if (ending && frame == null && synchronized(buffer) { buffer.isEmpty() }) break
                gaps = if (frame == null) gaps + 1 else 0
                val samples = frame?.let(MuLaw::decode) ?: silence
                var offset = 0
                while (offset < samples.size && !stopped.get()) {
                    val written = player.write(samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING)
                    check(written > 0)
                    offset += written
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
            if (!stopped.get()) onFailure()
        } finally {
            runCatching { track?.stop() }
            track?.release()
        }
    }

    fun offer(sequence: Int, audio: ByteArray) {
        synchronized(buffer) {
            if (sequence in next..(next + 100) && buffer.size < 20) buffer.putIfAbsent(sequence, audio)
        }
    }

    fun drain() {
        ending = true
    }

    override fun close() {
        stopped.set(true)
        worker.interrupt()
    }
}
