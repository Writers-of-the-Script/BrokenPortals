package dev.dominiklol.brokenportals.impl.gun

import kotlin.math.abs

internal object PortalGunFit {
    private const val EPS = 1.0e-4

    data class Area(val u0: Double, val v0: Double, val u1: Double, val v1: Double) {
        fun overlaps(o: Area) = u0 < o.u1 - EPS && u1 > o.u0 + EPS && v0 < o.v1 - EPS && v1 > o.v0 + EPS
        fun contains(u: Double, v: Double) = u in u0..u1 && v in v0..v1
    }

    data class Spot(val u: Double, val v: Double)

    fun area(u: Double, v: Double, width: Double, height: Double) =
        Area(u - width / 2, v - height / 2, u + width / 2, v + height / 2)

    fun fits(area: Area, solid: List<Area>, blocked: List<Area>): Boolean {
        if (blocked.any { it.overlaps(area) }) return false
        val near = solid.filter { it.overlaps(area) }
        fun cuts(from: Double, to: Double, edges: List<Double>) =
            buildList {
                edges.filterTo(this) { it > from && it < to }
                add(from)
                add(to)
            }.sorted()

        val us = cuts(area.u0, area.u1, near.flatMap { (val u0, val u1) -> listOf(u0, u1) })
        val vs = cuts(area.v0, area.v1, near.flatMap { (val v0, val v1) -> listOf(v0, v1) })
        
        for (i in 1 until us.size) for (k in 1 until vs.size) {
            if (us[i] - us[i - 1] < EPS || vs[k] - vs[k - 1] < EPS) continue
            val u = (us[i] + us[i - 1]) / 2
            val v = (vs[k] + vs[k - 1]) / 2
            if (near.none { it.contains(u, v) }) return false
        }
        return true
    }

    fun find(
        u: Double, v: Double, width: Double, height: Double, bump: Double, solid: List<Area>, blocked: List<Area>,
    ): Spot? {
        if (fits(area(u, v, width, height), solid, blocked)) return Spot(u, v)

        fun steps(at: Double, inner: List<Double>, outer: List<Double>) =
            buildList {
                addAll(inner)
                addAll(outer)
                add(at)
            }.filter { abs(it - at) <= bump }.distinct().sortedBy { abs(it - at) }

        val w = width / 2
        val h = height / 2

        val us =
            steps(u, solid.flatMap { (val u0, val u1) -> listOf(u0 + w, u1 - w) }, blocked.flatMap { (val u0, val u1) ->
                listOf(
                    u0 - w, u1 + w
                )
            })

        val vs =
            steps(v, solid.flatMap { (val v0, val v1) -> listOf(v0 + h, v1 - h) }, blocked.flatMap { (val v0, val v1) ->
                listOf(
                    v0 - h, v1 + h
                )
            })

        var best: Spot? = null
        var bestDistance = Double.MAX_VALUE

        for (a in us) for (b in vs) {
            val distance = (a - u) * (a - u) + (b - v) * (b - v)
            if (distance >= bestDistance) break
            if (!fits(area(a, b, width, height), solid, blocked)) continue
            best = Spot(a, b)
            bestDistance = distance
        }
        return best
    }
}
