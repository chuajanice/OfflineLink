package com.offlinelink.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal enum class BluetoothLinkState { IDLE, CONNECTING, CONNECTED }

internal data class PairedPhone(val address: String, val name: String, val state: BluetoothLinkState)
internal data class IncomingBluetoothPeer(val fingerprint: String?)

@SuppressLint("MissingPermission")
internal class BluetoothLinks(
    context: Context,
    private val profile: Profile,
    private val onConnected: (StreamLink, String) -> Unit,
    private val incomingPolicy: (String) -> IncomingBluetoothPeer?,
    private val onFrame: (StreamLink, MeshFrame) -> Unit,
    private val onDisconnected: (StreamLink) -> Unit,
    private val onDevicesChanged: () -> Unit,
    private val onError: (String) -> Unit,
    private val onUnavailable: (String) -> Unit
) : Closeable {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val listener = Executors.newSingleThreadExecutor()
    private val readers = Executors.newFixedThreadPool(4)
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private val lock = Any()
    private val connections = mutableMapOf<String, Connection>()
    private var server: BluetoothServerSocket? = null
    @Volatile private var closed = false

    fun pairedPhones(): List<PairedPhone> {
        val states = synchronized(lock) { connections.mapValues { it.value.state } }
        return adapter?.bondedDevices.orEmpty().map {
            PairedPhone(it.address, it.name ?: "Paired device", states[it.address] ?: BluetoothLinkState.IDLE)
        }.sortedBy { it.name }
    }

    fun start() {
        listener.execute {
            try {
                val bluetooth = adapter?.takeIf { it.isEnabled } ?: run {
                    if (!closed) onUnavailable("Turn on Bluetooth and try again.")
                    return@execute
                }
                bluetooth.listenUsingRfcommWithServiceRecord("OfflineLink", serviceId).use { active ->
                    synchronized(lock) {
                        if (closed) return@execute
                        server = active
                    }
                    while (!closed) {
                        val socket = active.accept()
                        val policy = incomingPolicy(socket.remoteDevice.address)
                        if (policy == null) runCatching { socket.close() }
                        else open(socket, outbound = false, expectedPeer = policy.fingerprint, quiet = true)
                    }
                }
            } catch (_: Exception) {
                if (!closed) onUnavailable("OfflineLink could not listen for Bluetooth connections. Check Bluetooth and try again.")
            }
        }
    }

    fun connect(address: String, expectedPeer: String? = null, quiet: Boolean = false) {
        try {
            val device = adapter?.bondedDevices?.firstOrNull { it.address == address } ?: run {
                if (!quiet) onError("Pair this phone in Android Bluetooth settings first.")
                return
            }
            open(device.createRfcommSocketToServiceRecord(serviceId), outbound = true, expectedPeer, quiet)
        } catch (_: Exception) {
            if (!quiet) onError("Could not start the paired Bluetooth link.")
        }
    }

    fun disconnect(address: String) {
        val connection = synchronized(lock) { connections[address]?.also { it.cancelled = true } }
        runCatching { connection?.socket?.close() }
    }

    private fun open(socket: BluetoothSocket, outbound: Boolean, expectedPeer: String?, quiet: Boolean) {
        val address = socket.remoteDevice.address
        val connection = Connection(socket, outbound)
        var displaced: Connection? = null
        val tracked = synchronized(lock) {
            val existing = connections[address]
            when {
                closed -> false
                existing == null && connections.size < 4 -> {
                    connections[address] = connection
                    true
                }
                existing?.outbound == true && existing.state == BluetoothLinkState.CONNECTING &&
                    !outbound && expectedPeer != null && preferIncoming(profile.id, expectedPeer) -> {
                    existing.cancelled = true
                    displaced = existing
                    connections[address] = connection
                    true
                }
                else -> false
            }
        }
        runCatching { displaced?.socket?.close() }
        if (!tracked) {
            runCatching { socket.close() }
            if (outbound && !quiet && !closed) onError("This device already has a connection attempt, or the four-link limit was reached.")
            return
        }
        onDevicesChanged()
        runCatching {
            readers.execute {
                try {
                    socket.use {
                        val timeout = timer.schedule({ runCatching { socket.close() } }, 12, TimeUnit.SECONDS)
                        val input: DataInputStream
                        val output: DataOutputStream
                        val peer: Peer
                        try {
                            if (outbound) socket.connect()
                            input = DataInputStream(socket.inputStream.buffered())
                            output = DataOutputStream(socket.outputStream.buffered())
                            peer = authenticate(input, output, expectedPeer)
                        } finally {
                            timeout.cancel(false)
                        }
                        if (closed || connection.cancelled) return@execute
                        synchronized(lock) { connection.state = BluetoothLinkState.CONNECTED }
                        onDevicesChanged()
                        StreamLink(peer, socket, output).use { link ->
                            onConnected(link, address)
                            var probeTimer = timer.schedule({ link.close() }, 17, TimeUnit.SECONDS)
                            try {
                                link.receive(input) { source, frame ->
                                    if (frame is MeshFrame.Probe) {
                                        probeTimer.cancel(false)
                                        probeTimer = timer.schedule({ link.close() }, 17, TimeUnit.SECONDS)
                                    }
                                    onFrame(source, frame)
                                }
                            } finally {
                                probeTimer.cancel(false)
                                onDisconnected(link)
                            }
                        }
                    }
                } catch (_: Exception) {
                    if (outbound && !quiet && !closed && !connection.cancelled) {
                        onError("Bluetooth connection ended. Keep OfflineLink active on both phones and reconnect.")
                    }
                } finally {
                    remove(address, connection)
                }
            }
        }.onFailure {
            runCatching { socket.close() }
            remove(address, connection)
        }
    }

    private fun remove(address: String, connection: Connection) {
        synchronized(lock) { connections.remove(address, connection) }
        onDevicesChanged()
    }

    private fun authenticate(input: DataInputStream, output: DataOutputStream, expectedPeer: String?): Peer {
        val identity = Identity.signingIdentity()
        val nonce = ByteArray(32).also(SecureRandom()::nextBytes)
        val name = profile.name
        val certificate = identity.second.encoded
        output.writeUTF("OfflineLink/RFCOMM/1")
        output.writeUTF(name)
        output.write(nonce)
        output.writeShort(certificate.size)
        output.write(certificate)
        output.flush()

        require(input.readUTF() == "OfflineLink/RFCOMM/1")
        val remoteName = input.readUTF()
        require(validUsername(remoteName))
        val remoteNonce = ByteArray(32).also(input::readFully)
        val remoteCert = CertificateFactory.getInstance("X.509")
            .generateCertificate(input.readField(1800).inputStream()) as X509Certificate
        val remoteId = Identity.fingerprint(remoteCert)
        require(remoteId != profile.id && (expectedPeer == null || remoteId == expectedPeer))
        val signed = Identity.sign(identity.first, transcript(profile.id, name, nonce, remoteId, remoteNonce))
        output.writeShort(signed.size)
        output.write(signed)
        output.flush()
        val proof = input.readField(160)
        require(Identity.verify(remoteCert, transcript(remoteId, remoteName, remoteNonce, profile.id, nonce), proof))
        return Peer(remoteId, remoteName)
    }

    private fun transcript(id: String, name: String, nonce: ByteArray, target: String, remoteNonce: ByteArray) = encodeBytes {
        writeUTF("OfflineLink/bridge-authentication/v1")
        writeUTF(id)
        writeUTF(name)
        write(nonce)
        writeUTF(target)
        write(remoteNonce)
    }

    private fun DataInputStream.readField(max: Int): ByteArray {
        val size = readUnsignedShort()
        require(size in 1..max)
        return ByteArray(size).also(::readFully)
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            runCatching { server?.close() }
            connections.values.forEach { runCatching { it.socket.close() } }
        }
        listener.shutdownNow()
        readers.shutdownNow()
        timer.shutdownNow()
    }

    private class Connection(val socket: BluetoothSocket, val outbound: Boolean) {
        var state = BluetoothLinkState.CONNECTING
        @Volatile var cancelled = false
    }

    private companion object {
        val serviceId: UUID = UUID.fromString("a263115f-e770-400e-af04-86aa61053eb6")
    }
}
