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
    private val expectedPeer: String?,
    private val onConnected: (StreamLink) -> Unit,
    private val onFrame: (StreamLink, MeshFrame) -> Unit,
    private val onDisconnected: (StreamLink) -> Unit,
    private val onError: (String) -> Unit
) : Closeable {
    private val acceptor = Executors.newSingleThreadExecutor()
    private val readers = Executors.newFixedThreadPool(maxNeighbors)
    private val lock = Any()
    @Volatile private var closed = false
    private val sockets = mutableSetOf<Socket>()
    private var server: ServerSocket? = null

    fun start() {
        acceptor.execute {
            try {
                val tls = Identity.tls(if (group.owner) null else expectedPeer)
                if (group.owner) listen(tls) else connect(tls)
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
                val candidate = listener.accept()
                if (!track(candidate)) {
                    candidate.close()
                    continue
                }
                runCatching {
                    readers.execute {
                        candidate.use {
                            try {
                                exchange(context, candidate)
                            } catch (_: IOException) {
                                // A client's failed handshake must not interrupt other clients.
                            } finally {
                                untrack(candidate)
                            }
                        }
                    }
                }.onFailure { candidate.close(); untrack(candidate) }
            }
        }
    }

    private fun connect(context: SSLContext) {
        var attempts = 0
        var pinned = expectedPeer
        while (!closed && attempts < 6) {
            try {
                Socket().use { candidate ->
                    if (!track(candidate)) return
                    try {
                        candidate.bind(InetSocketAddress(group.local, 0))
                        candidate.connect(InetSocketAddress(group.host, port), 4200)
                        exchange(context, candidate, pinned) { peer ->
                            attempts = 0
                            pinned = peer.id
                        }
                    } finally {
                        untrack(candidate)
                    }
                }
            } catch (_: IOException) {
                if (!closed && attempts == 0) onError("Waiting for the direct link to reconnect.")
            }
            if (!closed) {
                attempts++
                Thread.sleep(1400)
            }
        }
        if (!closed) onError("The group owner is unavailable. Disconnect and rejoin if the group ended.")
    }

    private fun exchange(context: SSLContext, candidate: Socket, pin: String? = null, connected: (Peer) -> Unit = {}) {
        candidate.soTimeout = 5000
        candidate.tcpNoDelay = true
        val tls = context.socketFactory.createSocket(candidate, candidate.inetAddress.hostAddress, candidate.port, true) as SSLSocket
        tls.use {
            tls.useClientMode = !group.owner
            tls.enabledProtocols = arrayOf("TLSv1.3")
            if (group.owner) tls.needClientAuth = true
            tls.startHandshake()
            val peerId = Identity.fingerprint(tls.session.peerCertificates.first() as X509Certificate)
            if (peerId == profile.id || (pin != null && pin != peerId)) throw IOException("Unexpected peer identity")
            val input = DataInputStream(tls.inputStream.buffered())
            val output = DataOutputStream(tls.outputStream.buffered())
            Protocol.write(output, Packet(Kind.HELLO, body = profile.name))
            val hello = Protocol.read(input)
            if (hello.kind != Kind.HELLO) throw IOException("Missing peer hello")
            tls.soTimeout = 18_000
            val peer = Peer(peerId, hello.body)
            connected(peer)
            StreamLink(peer, StreamLink.Radio.WIFI, tls, output).use { link ->
                onConnected(link)
                try {
                    link.receive(input, onFrame)
                } finally {
                    onDisconnected(link)
                }
            }
        }
    }

    private fun track(socket: Socket): Boolean = synchronized(lock) {
        !closed && sockets.size < maxNeighbors && sockets.add(socket)
    }

    private fun untrack(socket: Socket) {
        synchronized(lock) { sockets.remove(socket) }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            sockets.forEach { runCatching { it.close() } }
            runCatching { server?.close() }
        }
        acceptor.shutdownNow()
        readers.shutdownNow()
    }

    private companion object {
        const val port = 39461
    }
}
