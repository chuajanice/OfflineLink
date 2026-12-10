package com.offlinelink.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID

internal data class NodeNotice(
    val peer: Peer,
    val key: ByteArray,
    val certificate: ByteArray,
    val timestamp: Long,
    val topology: Topology
) {
    fun encode(): ByteArray = encodeBytes {
        writeUTF(peer.id)
        writeUTF(peer.name)
        writeBytesSized(key)
        writeBytesSized(certificate)
        writeLong(timestamp)
        writeBoolean(topology.relay)
        writeByte(topology.edges.size)
        topology.edges.forEach { edge ->
            writeUTF(edge.to)
            writeShort(edge.cost)
        }
    }

    companion object {
        fun read(bytes: ByteArray): NodeNotice = decodeBytes(bytes) {
            val origin = readDevice()
            val name = readUTF()
            require(validUsername(name))
            val key = readBytesSized(256)
            val certificate = readBytesSized(1800)
            val timestamp = readLong()
            val enabled = readBoolean()
            val count = readUnsignedByte()
            require(count <= maxNeighbors)
            val edges = List(count) {
                Edge(readDevice(), readUnsignedShort()).also { require(it.to != origin && it.cost in 1..6000) }
            }
            require(edges.distinctBy { it.to }.size == edges.size)
            NodeNotice(Peer(origin, name), key, certificate, timestamp, Topology(enabled, edges))
        }
    }
}

internal sealed interface MeshFrame {
    data class Probe(val echo: Boolean, val number: Long) : MeshFrame
    data class Notice(val contents: ByteArray, val signature: ByteArray, val remaining: Int) : MeshFrame
    data class Mail(
        val source: String, val destination: String, val id: UUID, val sequence: Long,
        val timestamp: Long, val remaining: Int, val content: ByteArray
    ) : MeshFrame {
        fun aad(): ByteArray = encodeBytes {
            writeUTF("OfflineLink/mail/v1")
            writeUTF(source)
            writeUTF(destination)
            writeLong(id.mostSignificantBits)
            writeLong(id.leastSignificantBits)
            writeLong(sequence)
            writeLong(timestamp)
        }
    }
}

internal object MeshWire {
    fun write(output: DataOutputStream, frame: MeshFrame) {
        output.writeBytesSized(encodeBytes {
            when (frame) {
                is MeshFrame.Probe -> {
                    writeByte(if (frame.echo) 2 else 1)
                    writeLong(frame.number)
                }
                is MeshFrame.Notice -> {
                    writeByte(3)
                    writeByte(frame.remaining)
                    writeBytesSized(frame.contents)
                    writeBytesSized(frame.signature)
                }
                is MeshFrame.Mail -> {
                    writeByte(4)
                    writeByte(frame.remaining)
                    writeUTF(frame.source)
                    writeUTF(frame.destination)
                    writeLong(frame.id.mostSignificantBits)
                    writeLong(frame.id.leastSignificantBits)
                    writeLong(frame.sequence)
                    writeLong(frame.timestamp)
                    writeBytesSized(frame.content)
                }
            }
        })
        output.flush()
    }

    fun read(input: DataInputStream): MeshFrame = try {
        decodeBytes(input.readBytesSized(10_000)) {
            when (val type = readUnsignedByte()) {
                1, 2 -> MeshFrame.Probe(type == 2, readLong())
                3 -> {
                    val remaining = readHops()
                    MeshFrame.Notice(readBytesSized(3800), readBytesSized(160), remaining)
                }
                4 -> {
                    val remaining = readHops()
                    val source = readDevice()
                    val destination = readDevice()
                    require(source != destination)
                    val id = UUID(readLong(), readLong())
                    val sequence = readLong()
                    require(sequence > 0)
                    MeshFrame.Mail(source, destination, id, sequence, readLong(), remaining, readBytesSized(6500))
                }
                else -> throw IOException("Unknown mesh frame")
            }
        }
    } catch (error: IllegalArgumentException) {
        throw IOException("Invalid mesh frame", error)
    }
}

internal fun encodeBytes(write: DataOutputStream.() -> Unit): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use(write)
    return bytes.toByteArray()
}

internal fun <T> decodeBytes(bytes: ByteArray, decode: DataInputStream.() -> T): T =
    DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        decode(input).also { require(input.available() == 0) }
    }

private fun DataOutputStream.writeBytesSized(bytes: ByteArray) {
    require(bytes.size <= 65535)
    writeShort(bytes.size)
    write(bytes)
}

private fun DataInputStream.readBytesSized(limit: Int): ByteArray {
    val size = readUnsignedShort()
    if (size !in 1..limit) throw IOException("Invalid mesh field length")
    return ByteArray(size).also(::readFully)
}

private fun DataInputStream.readDevice() = readUTF().also { require(deviceIdPattern.matches(it)) }
private fun DataInputStream.readHops() = readUnsignedByte().also { require(it in 1..maxHops) }

/** Tracks authenticated sequence numbers while allowing packets to arrive on different paths. */
internal class ReplayWindow {
    private val ring = LongArray(2048)
    private var newest = 0L

    fun accept(sequence: Long): Boolean {
        if (sequence < 1 || sequence <= newest - ring.size) return false
        val slot = (sequence % ring.size).toInt()
        if (ring[slot] == sequence) return false
        ring[slot] = sequence
        newest = maxOf(newest, sequence)
        return true
    }
}
