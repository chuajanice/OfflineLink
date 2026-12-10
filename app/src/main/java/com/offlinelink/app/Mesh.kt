package com.offlinelink.app

import android.os.SystemClock
import java.util.Base64
import java.util.UUID
import kotlin.math.roundToInt

internal data class Reachable(val peer: Peer, val route: Route, val radio: StreamLink.Radio?)

internal class Mesh(
    private val profile: Profile,
    private val batteryPercent: () -> Int,
    private val onRoutes: (Map<String, Reachable>) -> Unit,
    private val onPayload: (Peer, MeshFrame.Mail, ByteArray) -> Unit
) {
    private val crypto = MeshCrypto(profile)
    private val links = mutableMapOf<StreamLink, Neighbor>()
    private val nodes = mutableMapOf<String, KnownNode>()
    private val seenMail = LinkedHashMap<UUID, Long>()
    private val replay = LinkedHashMap<String, ReplayWindow>()
    private var sequence = 0L
    private var routes = emptyMap<String, Route>()
    private var lastAnnounced = 0L
    private var lastTimestamp = 0L
    private var lastProbe = 0L
    var relay = false
        set(value) {
            if (field == value) return
            field = value
            announce()
        }

    fun join(link: StreamLink): Boolean {
        val connectedIds = links.keys.map { it.peer.id }.toSet()
        if (link.peer.id !in connectedIds && connectedIds.size >= maxNeighbors) return false
        links.keys.firstOrNull { it.peer.id == link.peer.id && it.radio == link.radio }?.let {
            links.remove(it)
            it.close()
        }
        links[link] = Neighbor(link)
        // Synchronize the recent graph on a new link. Data forwarding is a separate opt-in.
        if (relay) nodes.values.filter(::fresh).forEach {
            if (it.frame.remaining > 1) link.send(it.frame.copy(remaining = it.frame.remaining - 1))
        }
        announce()
        return true
    }

    fun leave(link: StreamLink) {
        if (links.remove(link) != null) announce()
    }

    fun receive(link: StreamLink, frame: MeshFrame) {
        val neighbor = links[link] ?: return
        when (frame) {
            is MeshFrame.Probe -> {
                if (!frame.echo) link.send(frame.copy(echo = true))
                else if (frame.number == neighbor.lastPing && neighbor.probeWaiting) {
                    val rtt = (SystemClock.elapsedRealtime() - frame.number).coerceIn(1, 5000).toInt()
                    neighbor.rtt = (neighbor.rtt * 0.75 + rtt * 0.25).roundToInt()
                    neighbor.loss = (neighbor.loss - 1).coerceAtLeast(0)
                    neighbor.probeWaiting = false
                }
            }
            is MeshFrame.Notice -> receiveNotice(link, frame)
            is MeshFrame.Mail -> receiveMail(link, frame)
        }
    }

    fun send(peerId: String, payload: ByteArray, realtime: Boolean = false): Boolean {
        val target = nodes[peerId]?.takeIf(::fresh) ?: return false
        val next = routes[peerId]?.next ?: return false
        val mail = MeshFrame.Mail(profile.id, peerId, UUID.randomUUID(), ++sequence,
            System.currentTimeMillis(), maxHops, byteArrayOf())
        val encrypted = runCatching { crypto.encrypt(mail, target.notice, payload) }.getOrNull() ?: return false
        return sendOnLink(next, mail.copy(content = byteArrayOf(if (realtime) 1 else 0) + encrypted), realtime)
    }

    fun tick() {
        val now = SystemClock.elapsedRealtime()
        val expired = nodes.filterValues { now - it.receivedAt > 180_000 }.keys
        expired.forEach { nodes.remove(it); crypto.forget(it) }
        seenMail.entries.removeAll { now - it.value > 120_000 }
        if (now - lastProbe >= 3000) {
            lastProbe = now
            links.values.forEach {
                if (it.probeWaiting) it.loss = (it.loss + 1).coerceAtMost(12)
                it.probeWaiting = true
                it.lastPing = now
                it.link.send(MeshFrame.Probe(false, now))
            }
        }
        if (links.isNotEmpty() && now - lastAnnounced >= 6500) announce()
        else if (routes.keys.any { nodes[it]?.let(::fresh) != true }) recalculate()
    }

    private fun receiveNotice(from: StreamLink, frame: MeshFrame.Notice) {
        val notice = crypto.verify(frame) ?: return
        val id = notice.peer.id
        val time = System.currentTimeMillis()
        if (id == profile.id || notice.timestamp !in (time - 120_000)..(time + 120_000)) return
        if (nodes[id]?.notice?.timestamp?.let { it >= notice.timestamp } == true) return
        if (id !in nodes && nodes.size >= 64) {
            val stale = nodes.entries.firstOrNull { !fresh(it.value) }?.key ?: return
            nodes.remove(stale)
            crypto.forget(stale)
        }
        nodes[id] = KnownNode(notice, frame, SystemClock.elapsedRealtime())
        if (relay && frame.remaining > 1) {
            preferredLinks().values.filter { it.link.peer.id != from.peer.id }.forEach { it.link.send(frame.copy(remaining = frame.remaining - 1)) }
        }
        recalculate()
    }

    private fun receiveMail(from: StreamLink, frame: MeshFrame.Mail) {
        val origin = nodes[frame.source]?.takeIf(::fresh) ?: return
        val now = System.currentTimeMillis()
        if (frame.source == profile.id || frame.content.size < 29 || frame.id in seenMail ||
            frame.timestamp !in (now - 120_000)..(now + 120_000)) return
        if (frame.destination == profile.id) {
            val payload = crypto.decrypt(frame.copy(content = frame.content.copyOfRange(1, frame.content.size)), origin.notice)
                ?: return
            val session = "${frame.source}:${Base64.getEncoder().encodeToString(origin.notice.key)}"
            val window = replay.getOrPut(session, ::ReplayWindow)
            if (replay.size > 256) replay.remove(replay.keys.first())
            if (window.accept(frame.sequence)) {
                remember(frame.id)
                onPayload(origin.notice.peer, frame, payload)
            }
        } else if (relay && frame.remaining > 1) {
            val next = routes[frame.destination]?.next ?: return
            if (next == from.peer.id) return
            if (sendOnLink(next, frame.copy(remaining = frame.remaining - 1), frame.content[0].toInt() == 1)) {
                remember(frame.id)
            }
        }
    }

    private fun remember(id: UUID) {
        seenMail[id] = SystemClock.elapsedRealtime()
        if (seenMail.size > 8192) seenMail.remove(seenMail.keys.first())
    }

    private fun announce() {
        val edges = edges()
        lastAnnounced = SystemClock.elapsedRealtime()
        lastTimestamp = maxOf(System.currentTimeMillis(), lastTimestamp + 1)
        if (links.isNotEmpty()) runCatching {
            val frame = crypto.sign(Topology(relay, edges), lastTimestamp)
            preferredLinks().values.forEach { it.link.send(frame) }
        }
        recalculate(edges)
    }

    private fun recalculate(edges: List<Edge> = edges()) {
        val known = nodes.filterValues(::fresh)
        routes = Routing.compute(profile.id, edges, known.mapValues { it.value.notice.topology })
        val preferred = preferredLinks()
        onRoutes(routes.mapNotNull { (id, route) ->
            known[id]?.notice?.peer?.let { peer ->
                val radio = if (route.hops == 1) preferred[route.next]?.link?.radio else null
                id to Reachable(peer, route, radio)
            }
        }.toMap())
    }

    private fun fresh(node: KnownNode): Boolean = SystemClock.elapsedRealtime() - node.receivedAt <= 27_000

    private fun edges(): List<Edge> {
        val battery = batteryPercent()
        val penalty = if (battery in 0..20) (21 - battery) * 8 else 0
        return preferredLinks().map { (id, state) -> Edge(id, (cost(state) + penalty).coerceAtMost(6000)) }
    }

    private fun preferredLinks(): Map<String, Neighbor> = links.values.groupBy { it.link.peer.id }
        .mapValues { (_, options) -> options.minBy(::cost) }

    private fun sendOnLink(id: String, frame: MeshFrame.Mail, realtime: Boolean): Boolean =
        links.values.filter { it.link.peer.id == id }.sortedBy(::cost).any { it.link.send(frame, realtime) }

    private fun cost(state: Neighbor): Int =
        100 + state.rtt + state.loss * 150 + state.link.radio.penalty

    private data class Neighbor(
        val link: StreamLink, var rtt: Int = 50, var loss: Int = 0,
        var lastPing: Long = 0, var probeWaiting: Boolean = false
    )
    private data class KnownNode(val notice: NodeNotice, val frame: MeshFrame.Notice, val receivedAt: Long)
}
