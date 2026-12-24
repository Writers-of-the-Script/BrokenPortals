package dev.dominiklol.brokenportals.impl.compat.sable

import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import dev.dominiklol.brokenportals.api.PortalTransform
import org.joml.Quaterniond
import org.joml.Vector3d

object StaffBeam {
    const val MAX_HOPS = 4

    private const val EXIT_NUDGE = 1.0e-3

    private const val STOP_TOLERANCE = 1.0e-2

    class Hop(
        val portal: PortalControllerBlockEntity,
        val forward: PortalTransform,
        val back: PortalTransform,
        val entry: Vec3,
        val exit: Vec3,
        val at: Double,
    )

    @JvmStatic
    fun trace(
        level: Level,
        portals: Iterable<PortalControllerBlockEntity>,
        from: Vec3,
        dir: Vec3,
        length: Double,
        stopAt: ((Vec3, Vec3) -> Double?)? = null,
    ): List<Hop> {
        val hops = ArrayList<Hop>(1)
        var s = from
        var d = dir.normalize()
        var left = length
        var used = 0.0
        var skip: PortalControllerBlockEntity? = null

        while (hops.size < MAX_HOPS && left > 0.0) {
            val end = s.add(d.scale(left))
            var best: PortalControllerBlockEntity? = null
            var bestDist = left
            var bestPoint: Vec3? = null
            for (a in portals) {
                if (a === skip || a.isRemoved || a.exitOnly || a.isCrossDimension || a.linkedPos == null) continue
                if (!a.acceptsFrom(s)) continue
                val plane = a.portalPlane
                val d0 = plane.signedDistance(s)
                val d1 = plane.signedDistance(end)
                if (d0 * d1 >= 0.0) continue
                val p = s.lerp(end, d0 / (d0 - d1))
                if (!plane.containsLaterally(p)) continue
                val dist = p.distanceTo(s)
                if (dist < bestDist) { bestDist = dist; best = a; bestPoint = p }
            }
            val a = best ?: break
            val p = bestPoint ?: break

            if (stopAt != null) {
                val stop = stopAt(s, p)
                if (stop != null && stop < bestDist - STOP_TOLERANCE) break
            }

            val (b, forward) = PortalTeleport.pair(level, a) ?: break
            val back = b.transformTo(a) ?: break
            val exit = forward.point(p)
            hops += Hop(a, forward, back, p, exit, used + bestDist)

            used += bestDist
            left -= bestDist
            d = forward.vector(d).normalize()
            s = exit.add(d.scale(EXIT_NUDGE))
            skip = b
        }
        return hops
    }

    @JvmStatic
    fun forward(hops: List<Hop>, p: Vec3): Vec3 = hops.fold(p) { q, h -> h.forward.point(q) }

    @JvmStatic
    fun back(hops: List<Hop>, p: Vec3): Vec3 = hops.foldRight(p) { h, q -> h.back.point(q) }

    @JvmStatic
    fun mapping(hops: List<Hop>): SubLevelStraddle.Mapping? {
        var m: SubLevelStraddle.Mapping? = null
        for (h in hops) {
            val next = SubLevelStraddle.Mapping.of(h.forward)
            m = if (m == null) next else SubLevelStraddle.Mapping(
                Quaterniond(next.q).mul(m.q),
                next.q.transform(Vector3d(m.t)).add(next.t)
            )
        }
        return m
    }
}
