package com.offlinelink.app

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal class StreamLink(
    val peer: Peer,
    val radio: Radio,
    private val socket: Closeable,
    private val output: DataOutputStream
) : Closeable {
    enum class Radio(val penalty: Int) { WIFI(0), BLUETOOTH(180) }

    private val closed = AtomicBoolean()
    private val writer = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(32), ThreadPoolExecutor.AbortPolicy())

    fun send(frame: MeshFrame, live: Boolean = false): Boolean {
        val queued = System.nanoTime()
        if (live && writer.queue.remainingCapacity() <= 4) return false
        return !closed.get() && runCatching {
            writer.execute {
                if (live && System.nanoTime() - queued > 500_000_000L) return@execute
                try {
                    MeshWire.write(output, frame)
                } catch (_: IOException) {
                    close()
                }
            }
        }.isSuccess
    }

    fun receive(input: DataInputStream, onFrame: (StreamLink, MeshFrame) -> Unit) {
        var frameCount = 0
        var window = System.nanoTime()
        while (!closed.get()) {
            val frame = MeshWire.read(input)
            val now = System.nanoTime()
            if (now - window >= 1_000_000_000L) {
                window = now
                frameCount = 0
            }
            if (++frameCount > 240) throw IOException("Peer exceeded the frame rate limit")
            onFrame(this, frame)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
        writer.shutdownNow()
    }
}
