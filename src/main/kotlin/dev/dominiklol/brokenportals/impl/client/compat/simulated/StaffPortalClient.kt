package dev.dominiklol.brokenportals.impl.client.compat.simulated

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.companion.SableCompanion
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.sublevel.ClientSubLevel
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Position
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelStraddleClient
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.compat.sable.StaffBeam
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelStraddle
import dev.dominiklol.brokenportals.impl.compat.simulated.network.StaffCarrySync
import org.joml.Quaterniond
import org.joml.Vector3d
import java.util.*

object StaffPortalClient {
    private const val ROUTE_TOLERANCE = 1.0

    private var pendingView: SubLevelStraddle.Mapping? = null

    private var pendingLevel: ClientLevel? = null

    private class Carry(val body: UUID, val map: SubLevelStraddle.Mapping?)

    private val carries = HashMap<UUID, Carry>()

    @JvmStatic
    fun onCarrySync(s: StaffCarrySync) {
        val player = UUID(s.playerMost, s.playerLeast)
        val map = if (s.data.size < 7) null else SubLevelStraddle.Mapping(
            Quaterniond(s.data[0], s.data[1], s.data[2], s.data[3]),
            Vector3d(s.data[4], s.data[5], s.data[6]),
        )
        carries[player] = Carry(UUID(s.bodyMost, s.bodyLeast), map)
    }

    @JvmStatic
    fun clear() {
        carries.clear()
        pendingView = null
        pendingLevel = null
    }

    @JvmStatic
    fun pickForGrab(entity: Entity, range: Double, partial: Float, fluids: Boolean, vanilla: HitResult): HitResult {
        val r = pick(entity, range, partial, fluids, vanilla)
        pendingView = r.view
        pendingLevel = r.level
        return r.hit
    }

    @JvmStatic
    fun pickForHover(entity: Entity, range: Double, partial: Float, fluids: Boolean, vanilla: HitResult): HitResult =
        pick(entity, range, partial, fluids, vanilla).hit

    private class Picked(
        val hit: HitResult, val dist: Double, val view: SubLevelStraddle.Mapping?, val level: ClientLevel? = null
    )

    private fun pick(entity: Entity, range: Double, partial: Float, fluids: Boolean, vanilla: HitResult): Picked {
        val level = entity.level() as? ClientLevel ?: return Picked(vanilla, range, null)
        val eye = entity.getEyePosition(partial)
        val dir = entity.getViewVector(partial)
        val fluid = if (fluids) ClipContext.Fluid.ANY else ClipContext.Fluid.NONE
        fun clip(s: Vec3, e: Vec3): HitResult = level.clip(ClipContext(s, e, ClipContext.Block.OUTLINE, fluid, entity))
        fun dist(h: HitResult, from: Vec3): Double? =
            if (h.type == HitResult.Type.MISS) null else worldPoint(level, h.location).distanceTo(from)

        val hops = StaffBeam.trace(level, ClientPortalRegistry.snapshot(level), eye, dir, range) { s, e ->
            dist(
                clip(s, e), s
            )
        }
        val through: Picked = if (hops.isEmpty()) {
            Picked(vanilla, dist(vanilla, eye) ?: range, null)
        } else {
            val last = hops.last()
            val d = StaffBeam.forward(hops, eye.add(dir)).subtract(StaffBeam.forward(hops, eye)).normalize()
            val from = last.exit.add(d.scale(1.0e-3))
            val h = clip(from, from.add(d.scale(range - last.at)))
            val view = inverse(StaffBeam.mapping(hops))
            Picked(h, dist(h, from)?.let { it + last.at } ?: range, view)
        }

        var best = through
        imagePick(level, entity, eye, dir, minOf(range, best.dist), fluid)?.let {
            if (best.hit.type == HitResult.Type.MISS || it.dist < best.dist) best = it
        }
        crossPick(level, entity, eye, dir, minOf(range, best.dist), range, fluid)?.let {
            if (best.hit.type == HitResult.Type.MISS || it.dist < best.dist) best = it
        }
        return best
    }

    private fun crossPick(
        level: ClientLevel,
        entity: Entity,
        eye: Vec3,
        dir: Vec3,
        reach: Double,
        range: Double,
        fluid: ClipContext.Fluid,
    ): Picked? {
        var best: Picked? = null
        for (a in ClientPortalRegistry.snapshot(level)) {
            val hop = crossHop(a, eye, dir, reach) ?: continue
            val (world, t, at) = hop
            val p = eye.add(dir.scale(at))
            val d = t.vector(dir).normalize()
            val from = t.point(p).add(d.scale(1.0e-3))
            val h =
                world.clip(ClipContext(from, from.add(d.scale(range - at)), ClipContext.Block.OUTLINE, fluid, entity))
            if (h.type != HitResult.Type.BLOCK) continue
            if (SableCompanion.INSTANCE.getContaining(world, h.location as Position) == null) continue
            val dist = at + worldPoint(world, h.location).distanceTo(from)
            if (best == null || dist < best.dist) best =
                Picked(h, dist, SubLevelStraddle.Mapping.of(t).inverse(), world)
        }
        return best
    }

    @JvmRecord
    private data class CrossHop(val world: ClientLevel, val t: PortalTransform, val at: Double)

    private fun crossHop(
        a: PortalControllerBlockEntity, eye: Vec3, dir: Vec3, reach: Double
    ): CrossHop? {
        if (a.isRemoved || a.exitOnly || !a.isCrossDimension || !a.acceptsFrom(eye)) return null
        val plane = a.portalPlane
        val end = eye.add(dir.scale(reach))
        val d0 = plane.signedDistance(eye)
        val d1 = plane.signedDistance(end)
        if (d0 * d1 >= 0.0) return null
        val f = d0 / (d0 - d1)
        if (!plane.containsLaterally(eye.lerp(end, f))) return null
        val world = ClientDimensions.get(a.linkedDim)?.level ?: return null
        val bPos = a.linkedPos ?: return null
        val b = world.getBlockEntity(bPos) as? PortalControllerBlockEntity ?: return null
        if (b.linkedPos != a.blockPos) return null
        val t = a.transformTo(b) ?: return null
        return CrossHop(world, t, reach * f)
    }

    @JvmStatic
    fun containingForGrab(location: Position, original: () -> ClientSubLevel?): ClientSubLevel? {
        val other = pendingLevel ?: return original()
        return SableCompanion.INSTANCE.getContaining(other, location) as? ClientSubLevel ?: original()
    }

    private fun imagePick(
        level: ClientLevel, entity: Entity, eye: Vec3, dir: Vec3, reach: Double, fluid: ClipContext.Fluid
    ): Picked? {
        if (SubLevelStraddleClient.isEmpty()) return null
        val container = SubLevelContainer.getContainer(level) ?: return null
        var best: Picked? = null
        var bestDist = reach

        for (s in container.allSubLevels) {
            val sub = s ?: continue
            if (sub.isRemoved) continue
            val views = SubLevelStraddleClient.viewsOf(sub) ?: continue
            for (view in views) {
                val clip = view.image
                val d0 = side(clip, eye)
                if (d0 < 0.0) continue

                val imagePose = Pose3d(sub.renderPose())
                view.q.transform(imagePose.position()).add(view.t)
                imagePose.orientation().premul(view.q)

                var end = eye.add(dir.scale(bestDist))
                val d1 = side(clip, end)
                if (d1 < 0.0) end = eye.lerp(end, d0 / (d0 - d1))

                val from = imagePose.transformPositionInverse(eye)
                val to = imagePose.transformPositionInverse(end)
                val h = level.clip(ClipContext(from, to, ClipContext.Block.OUTLINE, fluid, entity))
                if (h.type != HitResult.Type.BLOCK || !owns(level, sub, (h as BlockHitResult).blockPos)) continue
                val d = h.location.distanceTo(from)
                if (d < bestDist) {
                    bestDist = d
                    best = Picked(h, d, SubLevelStraddle.Mapping(Quaterniond(view.q), Vector3d(view.t)))
                }
            }
        }
        return best
    }

    @JvmStatic
    fun holdDistance(eye: Vec3, objectPoint: Vec3): Double =
        eye.distanceTo(pendingView?.point(objectPoint) ?: objectPoint)

    @JvmStatic
    fun grabOrientation(player: UUID, body: UUID, real: Quaterniond): Quaterniond {
        val view = pendingView
        pendingView = null
        pendingLevel = null
        carries[player] = Carry(body, view?.inverse())
        return if (view == null) real else Quaterniond(view.q).mul(real)
    }

    @JvmStatic
    fun onLocalTeleport(player: UUID, t: SubLevelStraddle.Mapping, held: Quaterniond?) {
        held?.premul(t.q)
        val carry = carries[player] ?: return
        val inv = t.inverse()
        val m = carry.map
        val composed = if (m == null) inv else SubLevelStraddle.Mapping(
            Quaterniond(m.q).mul(inv.q), m.q.transform(Vector3d(inv.t)).add(m.t)
        )
        val still =
            composed.t.lengthSquared() < 1.0e-10 && kotlin.math.abs(kotlin.math.abs(composed.q.w) - 1.0) < 1.0e-10
        carries[player] = Carry(carry.body, if (still) null else composed)
    }

    @JvmStatic
    fun seenFrom(player: UUID, p: Vector3d): Vector3d {
        val m = carries[player]?.map ?: return p
        val v = m.inverse().point(Vec3(p.x, p.y, p.z))
        return p.set(v.x, v.y, v.z)
    }

    @JvmStatic
    fun route(level: ClientLevel, player: UUID, start: Vec3, end: Vec3): List<Pair<Vec3, Vec3>> {
        val portals = ClientPortalRegistry.snapshot(level)
        val straight = listOf(start to end)
        if (portals.none()) return straight

        val carry = carries[player]
        if (carry != null) {
            val map = carry.map ?: return straight
            val virtual = map.inverse().point(end)
            return through(level, portals, start, virtual, end) ?: crossRoute(level, start, virtual) ?: straight
        }

        var bestLen = if (StaffBeam.trace(level, portals, start, end.subtract(start), start.distanceTo(end))
                .isEmpty()
        ) start.distanceTo(end) else Double.MAX_VALUE
        var best: List<Pair<Vec3, Vec3>>? = null
        for (a in portals) {
            if (a.isRemoved || a.exitOnly || a.isCrossDimension) continue
            val (b, _) = PortalTeleport.pair(level, a) ?: continue
            val back = b.transformTo(a) ?: continue
            val virtual = back.point(end)
            val len = start.distanceTo(virtual)
            if (len >= bestLen) continue
            val pieces = through(level, portals, start, virtual, end) ?: continue
            bestLen = len
            best = pieces
        }
        return best ?: straight
    }

    private fun through(
        level: ClientLevel, portals: Iterable<PortalControllerBlockEntity>,
        start: Vec3, virtual: Vec3, end: Vec3,
    ): List<Pair<Vec3, Vec3>>? {
        val len = start.distanceTo(virtual)
        if (len < 1.0e-6) return null
        val hops = StaffBeam.trace(level, portals, start, virtual.subtract(start), len)
        if (hops.isEmpty() || StaffBeam.forward(hops, virtual).distanceTo(end) > ROUTE_TOLERANCE) return null
        val pieces = ArrayList<Pair<Vec3, Vec3>>(hops.size + 1)
        var from = start
        for (h in hops) {
            pieces += from to h.entry
            from = h.exit
        }
        pieces += from to end
        return pieces
    }

    private fun crossRoute(level: ClientLevel, start: Vec3, virtual: Vec3): List<Pair<Vec3, Vec3>>? {
        val len = start.distanceTo(virtual)
        if (len < 1.0e-6) return null
        val dir = virtual.subtract(start).scale(1.0 / len)
        var bestAt = Double.MAX_VALUE
        for (a in ClientPortalRegistry.snapshot(level)) {
            val hop = crossHop(a, start, dir, len) ?: continue
            if (hop.at < bestAt) bestAt = hop.at
        }
        if (bestAt == Double.MAX_VALUE) return null
        return listOf(start to start.add(dir.scale(bestAt)))
    }

    private fun inverse(m: SubLevelStraddle.Mapping?): SubLevelStraddle.Mapping? = m?.inverse()

    private fun owns(level: ClientLevel, sub: ClientSubLevel, pos: BlockPos): Boolean =
        SableCompanion.INSTANCE.getContaining(level, pos) === sub

    private fun side(clip: SubLevelStraddleClient.Clip, p: Vec3): Double =
        (p.x - clip.p.x) * clip.n.x + (p.y - clip.p.y) * clip.n.y + (p.z - clip.p.z) * clip.n.z

    private fun worldPoint(level: ClientLevel, p: Vec3): Vec3 =
        SableCompanion.INSTANCE.projectOutOfSubLevel(level, p as Position)
}
