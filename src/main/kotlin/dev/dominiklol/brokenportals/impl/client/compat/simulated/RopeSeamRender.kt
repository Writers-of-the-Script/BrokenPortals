package dev.dominiklol.brokenportals.impl.client.compat.simulated

import dev.ryanhcode.sable.companion.SableCompanion
import dev.ryanhcode.sable.sublevel.ClientSubLevel
import dev.simulated_team.simulated.content.blocks.rope.RopeStrandHolderBehavior
import dev.simulated_team.simulated.content.blocks.rope.strand.client.RopeStrandRenderer.RopeRenderPoint
import dev.simulated_team.simulated.util.SimMathUtils
import it.unimi.dsi.fastutil.objects.ObjectArrayList
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import org.joml.Quaternionf
import org.joml.Vector3d
import java.util.function.Supplier

object RopeSeamRender {
    private const val MAX_PORTALS = 4

    private const val SNAP_RANGE = 3.0

    private class Ctx(val level: ClientLevel, val end: Vec3?) {
        var queue: ArrayDeque<ObjectArrayList<RopeRenderPoint>>? = null
        var next: ObjectArrayList<RopeRenderPoint>? = null
    }

    private var ctx: Ctx? = null

    @JvmStatic
    fun render(be: BlockEntity, behavior: RopeStrandHolderBehavior, draw: Runnable) {
        val level = be.level as? ClientLevel
        if (level == null || !behavior.ownsRope() || ClientPortalRegistry.snapshot(level).isEmpty()) {
            draw.run()
            return
        }
        val end = behavior.clientStrand?.endAttachment?.let { worldOf(level, it) }
        val prev = ctx
        val c = Ctx(level, end)
        ctx = c
        try {
            draw.run()
            while (true) {
                c.next = c.queue?.removeFirstOrNull() ?: break
                draw.run()
            }
        } finally {
            ctx = prev
        }
    }

    @JvmStatic
    fun points(built: Supplier<ObjectArrayList<RopeRenderPoint>>): ObjectArrayList<RopeRenderPoint> {
        val c = ctx ?: return built.get()
        c.next?.let {
            c.next = null
            return it
        }
        if (c.queue != null) return built.get()
        val pieces = split(c.level, built.get())
        if (pieces.size > 1 && c.end != null) snapEnd(pieces.last(), c.end)
        c.queue = ArrayDeque(pieces.subList(1, pieces.size))
        return pieces[0]
    }

    private class Entry(
        val index: Int,
        val exit: PortalControllerBlockEntity,
        val t: PortalTransform,
        val at: Vec3,
        val f: Double,
    )

    private fun split(level: ClientLevel, all: List<RopeRenderPoint>): List<ObjectArrayList<RopeRenderPoint>> {
        val out = ArrayList<ObjectArrayList<RopeRenderPoint>>()
        val portals = ClientPortalRegistry.snapshot(level)
            .filter { !it.isRemoved && it.shouldRender && !it.isCrossDimension && !it.exitOnly }
        var cur: List<RopeRenderPoint> = all
        var cameOutOf: PortalControllerBlockEntity? = null

        for (n in 0 until MAX_PORTALS) {
            val e = firstEntry(level, portals, cur, cameOutOf) ?: break
            val i = e.index
            val head = ObjectArrayList<RopeRenderPoint>(i + 1)
            for (j in 0 until i) head += copy(cur[j])
            head += RopeRenderPoint(Quaternionf(cur[i - 1].orientation()), vec(e.at))
            out += head

            val q = e.t.rotationQuaternion()
            val tail = ArrayList<RopeRenderPoint>(cur.size - i + 1)
            tail += RopeRenderPoint(Quaternionf(q).mul(cur[i - 1].orientation()), vec(e.t.point(e.at)))
            for (j in i until cur.size) {
                tail += RopeRenderPoint(Quaternionf(q).mul(cur[j].orientation()), vec(e.t.point(pos(cur[j]))))
            }
            cur = tail
            cameOutOf = e.exit
        }

        out += ObjectArrayList<RopeRenderPoint>(cur.size).also { l -> cur.forEach { l += copy(it) } }
        return out
    }

    private fun snapEnd(piece: ObjectArrayList<RopeRenderPoint>, end: Vec3) {
        val n = piece.size
        if (n < 2) return
        if (pos(piece[n - 1]).distanceToSqr(end) > SNAP_RANGE * SNAP_RANGE) return

        val from = pos(piece[n - 2])
        val d = end.subtract(from)
        if (d.lengthSqr() < 1.0e-8) return
        val aim = aimAt(Vector3d(d.x, d.y, d.z).normalize())

        piece[n - 2] = RopeRenderPoint(aim, Vector3d(piece[n - 2].position()))
        piece[n - 1] = RopeRenderPoint(Quaternionf(aim), vec(end))
    }

    private fun aimAt(dir: Vector3d): Quaternionf =
        if (dir.y < -0.15) Quaternionf(SimMathUtils.getQuaternionfFromVectorRotation(Vector3d(0.0, -1.0, 0.0), dir)).rotateZ(Math.PI.toFloat())
        else Quaternionf(SimMathUtils.getQuaternionfFromVectorRotation(Vector3d(0.0, 1.0, 0.0), dir))

    private fun worldOf(level: ClientLevel, p: Vec3): Vec3 {
        val ship = SableCompanion.INSTANCE.getContaining(level, BlockPos.containing(p)) as? ClientSubLevel ?: return p
        return ship.renderPose().transformPosition(p)
    }

    private fun firstEntry(
        level: ClientLevel, portals: List<PortalControllerBlockEntity>, pts: List<RopeRenderPoint>,
        cameOutOf: PortalControllerBlockEntity?,
    ): Entry? {
        for (k in 1 until pts.size) {
            val p0 = pos(pts[k - 1])
            val p1 = pos(pts[k])
            var best: Entry? = null
            for (a in portals) {
                if (k == 1 && a === cameOutOf) continue
                val plane = a.portalPlane
                if (!plane.crosses(p0, p1) || !a.acceptsFrom(p0)) continue
                val (b, t) = PortalTeleport.pair(level, a) ?: continue
                val da = plane.signedDistance(p0)
                val db = plane.signedDistance(p1)
                val f = da / (da - db)
                if (best == null || f < best.f) best = Entry(k, b, t, p0.lerp(p1, f), f)
            }
            if (best != null) return best
        }
        return null
    }

    private fun pos(p: RopeRenderPoint): Vec3 = p.position().let { Vec3(it.x, it.y, it.z) }
    private fun vec(v: Vec3) = Vector3d(v.x, v.y, v.z)
    private fun copy(p: RopeRenderPoint) = RopeRenderPoint(Quaternionf(p.orientation()), Vector3d(p.position()))
}
