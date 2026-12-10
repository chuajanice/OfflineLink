package com.offlinelink.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class PairedPhone(val address: String, val name: String)

@SuppressLint("MissingPermission")
internal class BluetoothBridge(
    context: Context,
    private val profile: Profile,
    private val onConnected: (StreamLink) -> Unit,
    private val onFrame: (StreamLink, MeshFrame) -> Unit,
    private val onDisconnected: (StreamLink) -> Unit,
    private val onError: (String) -> Unit
) : Closeable {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val listener = Executors.newSingleThreadExecutor()
    private val readers = Executors.newFixedThreadPool(4)
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private val lock = Any()
    private val sockets = mutableMapOf<String, BluetoothSocket>()
    private var server: BluetoothServerSocket? = null
    @Volatile private var closed = false

    fun pairedPhones(): List<PairedPhone> = adapter?.bondedDevices.orEmpty()
        .map { PairedPhone(it.address, it.name ?: "Paired device") }
        .sortedBy { it.name }

    fun start() {
        listener.execute {
            try {
                val bluetooth = adapter?.takeIf { it.isEnabled } ?: throw IOException("Bluetooth unavailable")
                bluetooth.listenUsingRfcommWithServiceRecord("OfflineLink bridge", bridgeId).use { active ->
                    synchronized(lock) {
                        if (closed) return@execute
                        server = active
                    }
                    while (!closed) {
                        val socket = active.accept()
                        open(socket, outbound = false)
                    }
                }
            } catch (_: Exception) {
                if (!closed) onError("Bluetooth bridge unavailable. Confirm Bluetooth is on and toggle the bridge.")
            }
        }
    }

    fun connect(address: String) {
        try {
            val device = adapter?.bondedDevices?.firstOrNull { it.address == address }
                ?: return onError("Pair this phone in Android Bluetooth settings first.")
            open(device.createRfcommSocketToServiceRecord(bridgeId), outbound = true)
        } catch (_: Exception) {
            onError("Could not start the paired Bluetooth link.")
        }
    }

    private fun open(socket: BluetoothSocket, outbound: Boolean) {
        val address = socket.remoteDevice.address
        val tracked = synchronized(lock) {
            if (closed || sockets.size >= 4 || address in sockets) false
            else {
                sockets[address] = socket
                true
            }
        }
        if (!tracked) {
            runCatching { socket.close() }
            return
        }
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
                            peer = authenticate(input, output)
                        } finally {
                            timeout.cancel(false)
                        }
                        StreamLink(peer, StreamLink.Radio.BLUETOOTH, socket, output).use { link ->
                            onConnected(link)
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
                    if (outbound && !closed) onError("Paired link ended. Keep the bridge enabled on both phones and reconnect.")
                } finally {
                    synchronized(lock) { sockets.remove(address, socket) }
                }
            }
        }.onFailure {
            runCatching { socket.close() }
            synchronized(lock) { sockets.remove(address, socket) }
        }
    }

    private fun authenticate(input: DataInputStream, output: DataOutputStream): Peer {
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
        require(remoteId != profile.id)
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
            sockets.values.forEach { runCatching { it.close() } }
        }
        listener.shutdownNow()
        readers.shutdownNow()
        timer.shutdownNow()
    }

    private companion object {
        val bridgeId: UUID = UUID.fromString("a263115f-e770-400e-af04-86aa61053eb6")
    }
}
