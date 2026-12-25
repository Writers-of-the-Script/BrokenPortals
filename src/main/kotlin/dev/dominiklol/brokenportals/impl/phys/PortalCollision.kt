package dev.dominiklol.brokenportals.impl.phys

import com.google.common.collect.Iterables
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.dominiklol.brokenportals.impl.server.PortalPassHistory
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.BooleanOp
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.nextDown

object PortalCollision {
    private const val REACH = 1.5
    private const val CLOSED_SIDE_TOLERANCE = 1.0
    private const val CENTER_TOLERANCE = 0.07

    private const val MAX_EXTRA_DEPTH = 6.0

    private const val STUCK_DEPTH = 0.5

    private const val RAY_EPS = 1.0e-4
    private const val RAY_SLACK = 0.5

    private class Opening(
        val portal: PortalControllerBlockEntity,
        val box: AABB,
        val region: AABB,
        val customCut: AABB?,
        val axis: Direction.Axis,
        val plane: Double,
        val forward: Int,
        val side: PortalSide,
    ) {
        fun openSide(v: Double): Double {
            val d = (v - plane) * forward
            return when (side) {
                PortalSide.BOTH -> Double.MAX_VALUE
                PortalSide.FRONT -> d
                PortalSide.BACK -> -d
            }
        }

        fun partner(entity: Entity): PortalControllerBlockEntity? {
            val level = portal.level
            return when {
                level is ServerLevel -> PortalRoutes.partner(level.server, portal, entity as? ServerPlayer)
                level?.isClientSide == true -> PortalRouteClient.partner(portal, entity is Player)
                else -> null
            }
        }

        fun routedFor(entity: Entity): Boolean {
            if (portal.linkMode == PortalLinkMode.PAIR) return true
            val target = partner(entity) ?: return false
            return portal.transformTo(target) != null
        }

        fun entrySide(player: Player): Int {
            val distance = player.eyePosition.get(axis) - plane
            val signed = if (abs(distance) > 1e-7) distance else {
                val previous = Vec3(player.xo, player.yo + player.eyeHeight, player.zo)
                previous.get(axis) - plane
            }
            return when (side) {
                PortalSide.FRONT -> if (distance * forward >= -1e-7) forward else 0
                PortalSide.BACK -> if (distance * forward <= 1e-7) -forward else 0
                PortalSide.BOTH -> if (signed >= 0.0) 1 else -1
            }
        }

        // Clip to the aperture and the destination half-space. The movement
        // query and each physical block are clipped independently.
        fun farPart(bounds: AABB, entry: Int): AABB? {
            val lo = if (entry > 0) bounds.min(axis) else plane
            val hi = if (entry > 0) plane else bounds.max(axis)
            if (hi <= lo) return null
            val column = when (axis) {
                Direction.Axis.X -> AABB(lo, box.minY, box.minZ, hi, box.maxY, box.maxZ)
                Direction.Axis.Y -> AABB(box.minX, lo, box.minZ, box.maxX, hi, box.maxZ)
                Direction.Axis.Z -> AABB(box.minX, box.minY, lo, box.maxX, box.maxY, hi)
            }
            return if (column.intersects(bounds)) column.intersect(bounds) else null
        }

        fun unloadedBarrier(entry: Int): VoxelShape {
            val slab = extendAlongAxis(box, -entry * MAX_EXTRA_DEPTH)
            return Shapes.create(checkNotNull(farPart(slab, entry)))
        }

        fun accepts(eyeOnAxis: Double): Boolean = openSide(eyeOnAxis) > -CLOSED_SIDE_TOLERANCE

        fun behindPlane(pos: BlockPos): Boolean {
            if (side == PortalSide.BOTH) return true
            val center = when (axis) {
                Direction.Axis.X -> pos.x + 0.5
                Direction.Axis.Y -> pos.y + 0.5
                Direction.Axis.Z -> pos.z + 0.5
            }
            return openSide(center) <= 0.0
        }

        fun extendAlongAxis(box: AABB, depth: Double): AABB = box.expandTowards(
            if (axis == Direction.Axis.X) depth else 0.0,
            if (axis == Direction.Axis.Y) depth else 0.0,
            if (axis == Direction.Axis.Z) depth else 0.0,
        )

        fun tunnel(depth: Double): AABB = when (side) {
            PortalSide.FRONT -> extendAlongAxis(box, -forward * depth)
            PortalSide.BACK -> extendAlongAxis(box, forward * depth)
            PortalSide.BOTH -> extendAlongAxis(extendAlongAxis(box, -depth), depth)
        }
    }

    private class Motion(val own: AABB, val old: AABB, val path: AABB, val eyes: List<Vec3>) {
        companion object {
            fun of(entity: Entity, query: AABB): Motion {
                val own = entity.boundingBox
                val old = own.move(entity.xo - entity.x, entity.yo - entity.y, entity.zo - entity.z)
                val eyes = buildList {
                    add(entity.eyePosition)
                    add(Vec3(entity.xo, entity.yo + entity.eyeHeight, entity.zo))
                    if (entity is ServerPlayer) addAll(PortalPassHistory.recentEyes(entity))
                }
                return Motion(own, old, query.minmax(own).minmax(old), eyes)
            }
        }
    }

    private class Probe(val level: Level, val exit: PortalPlane, val side: Int)

    private val probe = ThreadLocal<Probe?>()

    @JvmStatic
    fun <T> probing(level: Level, exit: PortalPlane, side: Int, block: () -> T): T {
        val previous = probe.get()
        probe.set(Probe(level, exit, side))
        try {
            return block()
        } finally {
            probe.set(previous)
        }
    }

    private class Cached(val time: Long, val destinations: List<Opening>) {
        val localCuts = destinations.filter { it.portal.passThrough }
    }

    private val clientCache = WeakHashMap<Level, Cached>()
    private val serverCache = WeakHashMap<Level, Cached>()

    internal fun invalidateGeometry(level: Level) {
        (if (level.isClientSide) clientCache else serverCache).remove(level)
    }

    private fun localOpenings(level: Level): List<Opening> = cached(level).localCuts

    private fun cached(level: Level): Cached {
        val cache = if (level.isClientSide) clientCache else serverCache
        val time = level.gameTime
        cache[level]?.let { if (it.time == time) return it }
        return Cached(time, build(level)).also { cache[level] = it }
    }

    private fun build(level: Level): List<Opening> {
        val portals: Iterable<PortalControllerBlockEntity> = when {
            level.isClientSide -> ClientPortalRegistry.snapshot(level)
            level is ServerLevel -> ServerPortalRegistry.of(level)
            else -> emptyList()
        }

        var out: MutableList<Opening>? = null
        for (be in portals) {
            if (be.isRemoved || (be.linkedPos == null && be.linkMode != PortalLinkMode.MASTER) || be.exitOnly || !be.hasOpenAperture) continue
            val box = be.portalBox
            val axis = be.portalAxis
            val region = box.inflate(
                if (axis == Direction.Axis.X) REACH else 0.0,
                if (axis == Direction.Axis.Y) REACH else 0.0,
                if (axis == Direction.Axis.Z) REACH else 0.0,
            )
            if (out == null) out = ArrayList(2)

            val custom = be.thicknessBox?.let { be.collisionBox }
            
            out += Opening(be, box, region, custom, axis, box.center.get(axis), be.planeForward.axisDirection.step, be.side)
        }
        return out ?: emptyList()
    }

    fun interface LocalMove {
        fun collide(motion: Vec3): Vec3
    }

    private val moving = ThreadLocal<Player?>()

    @JvmStatic
    fun collide(player: Player, motion: Vec3, original: LocalMove): Vec3 {
        if (player.noPhysics || player.isSpectator || motion.lengthSqr() == 0.0 || probe.get() != null) {
            return original.collide(motion)
        }
        val previous = moving.get()
        if (previous === player) return original.collide(motion)
        moving.set(player)
        try {
            val local = original.collide(motion)
            if (local.lengthSqr() == 0.0) return local

            if (cached(player.level()).destinations.isEmpty()) return local
            val box = player.boundingBox

            val step = player.maxUpStep().toDouble()
            var query = box.expandTowards(local)

            if (local.horizontalDistanceSqr() > 0.0 && step > 0.0 && motion.y <= 0.0) {
                query = query.minmax(box.move(0.0, step, 0.0))
            }

            val spaces = ArrayList<PortalMovement.Space>(2)

            collectDestinations(player, query, blockUnloaded = true, nativeSpace = true) { transform, blocks ->
                val body = if (transform == null) box else mapBox(box, transform)
                spaces.add(PortalMovement.Space(body, blocks, transform))
            }

            if (spaces.isEmpty()) return local

            val level = player.level()
            val obstacles = ArrayList<VoxelShape>()

            obstacles.addAll(level.getEntityCollisions(player, query))
            for (shape in level.getBlockCollisions(player, query)) obstacles.add(shape)

            val border = level.worldBorder
            if (border.isInsideCloseToBorder(player, query)) obstacles.add(border.collisionShape)

            if (obstacles.isNotEmpty()) spaces.add(PortalMovement.Space(box, obstacles))
            return PortalMovement.resolve(spaces, local, motion, player.onGround(), step)
        } finally {
            moving.set(previous)
        }
    }

    @JvmStatic
    fun withDestinationBlocks(player: Player, query: AABB, local: Iterable<VoxelShape>): Iterable<VoxelShape> {
        if (moving.get() === player) return local
        val extra = destinationBlocks(player, query)

        return if (extra.isEmpty()) local else Iterables.concat(local, extra)
    }

    @JvmStatic
    fun supportedAcrossPortal(player: ServerPlayer): Boolean {
        val box = player.boundingBox
        val feet = AABB(box.minX, box.minY - 0.0625, box.minZ, box.maxX, box.minY, box.maxZ)
        return destinationBlocks(player, feet, blockUnloaded = false).isNotEmpty()
    }

    @JvmStatic
    fun hasPortalSupport(player: Player, feet: AABB): Boolean {
        collectDestinations(player, feet, blockUnloaded = false, nativeSpace = false) { _, blocks ->
            if (blocks.any { it.bounds().maxY <= feet.maxY + 1e-7 }) return true
        }

        return false
    }

    private fun destinationBlocks(
        player: Player, query: AABB, blockUnloaded: Boolean = true,
    ): List<VoxelShape> {
        val result = ArrayList<VoxelShape>()
        collectDestinations(player, query, blockUnloaded, nativeSpace = false) { _, blocks ->
            result.addAll(blocks)
        }
        return result
    }

    private inline fun collectDestinations(
        player: Player, query: AABB, blockUnloaded: Boolean, nativeSpace: Boolean,
        accept: (PortalTransform?, List<VoxelShape>) -> Unit,
    ) {
        if (probe.get() != null || player.isSpectator || player.noPhysics) return
        val own = player.boundingBox
        for (opening in cached(player.level()).destinations) {

            if (!opening.region.intersects(query) && !opening.region.intersects(own)) continue

            if (query.max(opening.axis) < opening.plane - MAX_EXTRA_DEPTH ||
                query.min(opening.axis) > opening.plane + MAX_EXTRA_DEPTH) continue

            val source = opening.portal

            if (source.isRemoved || source.exitOnly) continue

            val entry = opening.entrySide(player)
            if (entry == 0) continue

            val slice = opening.farPart(query, entry) ?: continue

            val target = opening.partner(player)

            if (target == null) {
                if (blockUnloaded && source.linkMode == PortalLinkMode.PAIR) {
                    accept(null, arrayListOf(opening.unloadedBarrier(entry)))
                }
                continue
            }

            val level = target.level ?: continue
            val forward = source.transformTo(target) ?: continue
            if (!preservesAxes(forward)) continue
            val inverse = target.transformTo(source) ?: continue

            val remote = mapBox(slice, forward)

            if (!loaded(level, remote)) {
                if (blockUnloaded) accept(null, arrayListOf(opening.unloadedBarrier(entry)))
                continue
            }

            val blocks = ArrayList<VoxelShape>()

            for (shape in level.getBlockCollisions(null, remote)) {
                for (part in shape.toAabbs()) {
                    if (!part.intersects(remote)) continue
                    val mapped = mapBox(part, inverse)
                    val solid = opening.farPart(mapped, entry) ?: continue
                    if (!solid.intersects(query)) continue
                    val bounds = when {
                        !nativeSpace -> solid
                        solid == mapped -> part
                        else -> mapBox(solid, forward)
                    }
                    val collision = Shapes.create(bounds)
                    if (!collision.isEmpty) blocks.add(collision)
                }
            }
            if (blocks.isNotEmpty()) accept(forward, blocks)
        }
    }

    private fun preservesAxes(transform: PortalTransform): Boolean {
        if (transform.isTranslation) return true

        fun aligned(v: Vec3): Boolean {
            val x = abs(v.x)
            val y = abs(v.y)
            val z = abs(v.z)
            return x + y + z - maxOf(x, y, z) < 1e-9
        }

        return aligned(transform.vector(Vec3(1.0, 0.0, 0.0))) &&
            aligned(transform.vector(Vec3(0.0, 1.0, 0.0)))
    }

    private fun mapBox(box: AABB, transform: PortalTransform): AABB = AABB(
        transform.point(Vec3(box.minX, box.minY, box.minZ)),
        transform.point(Vec3(box.maxX, box.maxY, box.maxZ)),
    )

    private fun loaded(level: Level, box: AABB): Boolean {
        val minX = SectionPos.blockToSectionCoord(box.minX)
        val maxX = SectionPos.blockToSectionCoord(box.maxX.nextDown())
        val minZ = SectionPos.blockToSectionCoord(box.minZ)
        val maxZ = SectionPos.blockToSectionCoord(box.maxZ.nextDown())

        for (x in minX..maxX) for (z in minZ..maxZ) {
            if (!level.chunkSource.hasChunk(x, z)) return false
        }

        return true
    }

    @JvmStatic
    fun collisionShape(entity: Entity, pos: BlockPos, shape: VoxelShape, query: AABB): VoxelShape {
        if (shape.isEmpty) return shape
        val p = probe.get()
        if (p != null) return exitShape(p, entity, pos, shape, query)
        val openings = localOpenings(entity.level())
        if (openings.isEmpty()) return shape

        val m = Motion.of(entity, query)
        var result = shape
        for (o in openings) {
            if (o.customCut == null && !o.behindPlane(pos)) continue
            if (!inOpening(o, m) || !o.routedFor(entity)) continue
            if (o.customCut != null && !entity.noPhysics && entity is Player && o.entrySide(entity) == 0) continue

            val entry = if (entity is Player && !entity.noPhysics) o.entrySide(entity) else 0
            val cut = o.customCut ?: if (entry != 0) {
                o.extendAlongAxis(o.box, -entry * MAX_EXTRA_DEPTH)
            } else {
                val depth = (m.path.max(o.axis) - m.path.min(o.axis)) -
                    (m.own.max(o.axis) - m.own.min(o.axis))
                o.tunnel(depth.coerceIn(0.0, MAX_EXTRA_DEPTH))
            }
            result = subtract(result, cut, pos)
            if (result.isEmpty) return result
        }
        return result
    }

    private fun exitShape(p: Probe, entity: Entity, pos: BlockPos, shape: VoxelShape, query: AABB): VoxelShape {
        if (p.side == 0) return shape
        val opening = localOpenings(p.level).firstOrNull {
            it.axis == p.exit.axis && it.box == p.exit.box && it.routedFor(entity)
        } ?: return shape

        val box = opening.customCut ?: opening.box
        if (!query.intersects(box)) return shape
        val axis = opening.axis
        val center = opening.plane
        val min = if (p.side < 0) maxOf(center, box.min(axis)) else box.min(axis)
        val max = if (p.side > 0) minOf(center, box.max(axis)) else box.max(axis)
        if (max <= min) return shape

        val cut = when (axis) {
            Direction.Axis.X -> AABB(min, box.minY, box.minZ, max, box.maxY, box.maxZ)
            Direction.Axis.Y -> AABB(box.minX, min, box.minZ, box.maxX, max, box.maxZ)
            Direction.Axis.Z -> AABB(box.minX, box.minY, min, box.maxX, box.maxY, max)
        }

        return subtract(shape, cut, pos)
    }

    @JvmStatic
    fun rayShape(entity: Entity, pos: BlockPos, shape: VoxelShape, from: Vec3, to: Vec3): VoxelShape {
        if (shape.isEmpty) return shape
        val openings = localOpenings(entity.level())
        if (openings.isEmpty()) return shape

        var result = shape

        for (o in openings) {
            if (o.customCut == null && !o.behindPlane(pos)) continue
            val cut = rayCut(o, from, to) ?: continue
            if (!o.routedFor(entity)) continue
            result = subtract(result, cut, pos)
            if (result.isEmpty) return result
        }

        return result
    }

    private fun rayCut(o: Opening, from: Vec3, to: Vec3): AABB? {
        val rayBox = AABB(from, to)

        if (o.customCut != null) {
            if (!rayBox.inflate(RAY_EPS).intersects(o.customCut)) return null
        } else if (!rayBox.intersects(o.region)) return null

        val a = (from.get(o.axis) - o.plane) * o.forward
        val b = (to.get(o.axis) - o.plane) * o.forward
        val s = when (o.side) {
            PortalSide.FRONT -> if (a > -RAY_EPS) 1 else return null
            PortalSide.BACK -> if (a < RAY_EPS) -1 else return null
            PortalSide.BOTH -> if (a > 0.0) 1 else if (a < 0.0) -1 else return null
        }
        val sa = a * s
        val sb = b * s
        if (sb >= sa) return null

        val t = (sa / (sa - sb)).coerceAtLeast(0.0)
        val hit = from.add(to.subtract(from).scale(t))
        if (!laterallyInside(o, hit, 0.0)) return null

        o.customCut?.let { return it }
        val depth = (max(0.0, -sb) + RAY_SLACK).coerceAtMost(MAX_EXTRA_DEPTH)
        val halfThickness = (o.box.max(o.axis) - o.box.min(o.axis)) / 2.0
        return o.extendAlongAxis(o.box, -s * o.forward * (depth - halfThickness).coerceAtLeast(0.0))
    }

    internal fun apertureShape(portal: PortalControllerBlockEntity, pos: BlockPos, shape: VoxelShape): VoxelShape {
        return if (!shape.isEmpty && portal.passThrough && !portal.exitOnly && portal.hasOpenAperture) subtract(shape, portal.collisionBox, pos) else shape
    }

    private fun subtract(shape: VoxelShape, cut: AABB, pos: BlockPos): VoxelShape {
        val local = cut.move(-pos.x.toDouble(), -pos.y.toDouble(), -pos.z.toDouble())
        if (!shape.bounds().intersects(local)) return shape
        return Shapes.join(shape, Shapes.create(local), BooleanOp.ONLY_FIRST)
    }

    @JvmStatic
    fun inOpening(entity: Entity): Boolean {
        val openings = localOpenings(entity.level())
        if (openings.isEmpty()) return false
        val m = Motion.of(entity, entity.boundingBox)
        return openings.any { inOpening(it, m) && it.routedFor(entity) }
    }

    @JvmStatic
    fun recoveryEye(entity: Entity, history: Collection<Vec3>): Vec3? {
        val openings = localOpenings(entity.level())

        if (openings.isEmpty()) return null
        if (entity.level().noCollision(entity, entity.boundingBox.deflate(1.0e-3))) return null

        val eye = entity.eyePosition

        for (o in openings) {
            if (o.side == PortalSide.BOTH) continue
            if (!laterallyInside(o, eye) || !o.routedFor(entity)) continue
            val d = o.openSide(eye.get(o.axis))

            val depth = o.customCut?.let {
                val far = if (o.side == PortalSide.FRONT) -o.forward else o.forward
                (if (far > 0) it.max(o.axis) - o.plane else o.plane - it.min(o.axis)).coerceAtLeast(0.0)
            } ?: ((o.box.max(o.axis) - o.box.min(o.axis)) / 2.0 + MAX_EXTRA_DEPTH)

            if (d > -STUCK_DEPTH || d < -depth) continue

            return history.lastOrNull { o.accepts(it.get(o.axis)) && o.openSide(it.get(o.axis)) > 0.0 } ?: continue
        }
        return null
    }

    private fun inOpening(o: Opening, m: Motion): Boolean {
        if (!m.path.intersects(o.customCut ?: o.region)) return false
        if (o.customCut != null) {

            val eye = m.eyes.first()

            return laterallyInside(o, eye, 0.0) && o.accepts(eye.get(o.axis))
        }

        if (!laterallyInside(o, m.own.center) && !laterallyInside(o, m.old.center) && !laterallyInside(o, m.path.center)) {
            return false
        }

        return m.eyes.any { o.accepts(it.get(o.axis)) }
    }

    private fun laterallyInside(o: Opening, c: Vec3, tolerance: Double = CENTER_TOLERANCE): Boolean {
        for (axis in Direction.Axis.entries) {
            if (axis == o.axis) continue
            val v = c.get(axis)
            if (v < o.box.min(axis) - tolerance || v > o.box.max(axis) + tolerance) return false
        }
        return true
    }
}

