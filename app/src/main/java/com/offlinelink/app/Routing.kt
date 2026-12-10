package com.offlinelink.app

import java.util.PriorityQueue

internal const val maxHops = 6
internal const val maxNeighbors = 8
internal data class Edge(val to: String, val cost: Int)
internal data class Topology(val relay: Boolean, val edges: List<Edge>)
internal data class Route(val next: String, val hops: Int, val cost: Int)

internal object Routing {
    fun compute(local: String, links: List<Edge>, topology: Map<String, Topology>, maxDistance: Int = maxHops): Map<String, Route> {
        data class Step(val node: String, val next: String, val hops: Int, val cost: Int)

        val queue = PriorityQueue(compareBy<Step> { it.cost }.thenBy { it.hops }.thenBy { it.next })
        links.forEach { queue.add(Step(it.to, it.to, 1, it.cost)) }
        val seen = mutableSetOf<Pair<String, Int>>()
        val routes = mutableMapOf<String, Route>()
        while (queue.isNotEmpty()) {
            val path = queue.remove()
            if (path.node == local || !seen.add(path.node to path.hops)) continue
            routes.putIfAbsent(path.node, Route(path.next, path.hops, path.cost))
            val current = topology[path.node] ?: continue
            if (!current.relay || path.hops == maxDistance) continue
            for (edge in current.edges) {
                // Both endpoints must advertise the connection before it carries relayed data.
                val reverse = topology[edge.to]?.edges?.firstOrNull { it.to == path.node } ?: continue
                if (edge.to != local) {
                    queue.add(Step(edge.to, path.next, path.hops + 1, path.cost + maxOf(edge.cost, reverse.cost)))
                }
            }
        }
        return routes
    }
}
