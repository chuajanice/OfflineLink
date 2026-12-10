package com.offlinelink.app

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLContext

internal class DirectTransport(
    private val group: DirectGroup,
    private val profile: Profile,
    expectedPeer: String?,
    private val onConnected: (Peer, Link) -> Unit,
    private val onPacket: (Link, Packet) -> Unit,
    private val onDisconnected: (Link) -> Unit,
    private val onError: (String) -> Unit
) : Closeable {
    private val reader = Executors.newSingleThreadExecutor()
    private val writer = Executors.newSingleThreadExecutor()
    private val lock = Any()
    @Volatile private var closed = false
    private var socket: Socket? = null
    private var server: ServerSocket? = null
    private var pinnedPeer = expectedPeer

    fun start() {
        reader.execute {
            try {
                val context = Identity.tls(pinnedPeer)
                if (group.owner) listen(context) else connect(context)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
                if (!closed) onError("Could not open the encrypted Wi-Fi Direct link. Disconnect and try again.")
            }
        }
    }

    private fun listen(context: SSLContext) {
        ServerSocket().use { listener ->
            synchronized(lock) {
                if (closed) return
                server = listener
                listener.reuseAddress = true
                listener.bind(InetSocketAddress(group.local, port))
            }
            while (!closed) {
                listener.accept().use { candidate ->
                    try {
                        exchange(context, candidate)
                    } catch (_: IOException) {
                        if (!closed) onError("The direct link ended or peer authentication failed. Waiting for a reconnect.")
                    }
                }
            }
        }
    }

    private fun connect(context: SSLContext) {
        var attempts = 0
        while (!closed && attempts < 5) {
            try {
                Socket().use { candidate -> exchange(context, candidate) { attempts = 0 } }
            } catch (_: IOException) {
                if (!closed) onError("Waiting for the encrypted link to reconnect.")
            }
            if (!closed) {
                attempts++
                Thread.sleep(1400)
            }
        }
        if (!closed) onError("Could not reconnect. Disconnect and select the device again.")
    }

    private fun exchange(context: SSLContext, candidate: Socket, connected: () -> Unit = {}) {
        synchronized(lock) {
            if (closed) return
            socket = candidate
        }
        try {
            if (!group.owner) {
                candidate.bind(InetSocketAddress(group.local, 0))
                candidate.connect(InetSocketAddress(group.host, port), 4200)
            }
            candidate.soTimeout = 5000
            val tls = context.socketFactory.createSocket(
                candidate, candidate.inetAddress.hostAddress, candidate.port, true
            ) as SSLSocket
            tls.use {
                tls.useClientMode = !group.owner
                tls.enabledProtocols = arrayOf("TLSv1.3")
                if (group.owner) tls.needClientAuth = true
                tls.startHandshake()
                val certificate = tls.session.peerCertificates.first() as X509Certificate
                val peerId = Identity.fingerprint(certificate)
                if (peerId == profile.id || (pinnedPeer != null && peerId != pinnedPeer)) {
                    throw IOException("Unexpected peer")
                }
                val input = DataInputStream(tls.inputStream.buffered())
                val output = DataOutputStream(tls.outputStream.buffered())
                Protocol.write(output, Packet(Kind.HELLO, body = profile.name))
                val hello = Protocol.read(input)
                if (hello.kind != Kind.HELLO) throw IOException("Missing peer hello")
                pinnedPeer = peerId
                tls.soTimeout = 18_000
                val link = Link(tls, output, this)
                connected()
                onConnected(Peer(peerId, hello.body), link)
                try {
                    while (!closed) onPacket(link, Protocol.read(input))
                } finally {
                    onDisconnected(link)
                }
            }
        } finally {
            synchronized(lock) {
                if (socket == candidate) socket = null
            }
        }
    }

    fun send(link: Link, packet: Packet) {
        if (closed) return
        runCatching {
            writer.execute {
                try {
                    if (!link.socket.isClosed) Protocol.write(link.output, packet)
                } catch (_: IOException) {
                    runCatching { link.socket.close() }
                }
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            runCatching { socket?.close() }
            runCatching { server?.close() }
        }
        reader.shutdownNow()
        writer.shutdownNow()
    }

    fun owns(link: Link): Boolean = !closed && link.transport === this

    internal class Link(
        val socket: SSLSocket,
        val output: DataOutputStream,
        val transport: DirectTransport
    )

    private companion object {
        const val port = 39461
    }
}
