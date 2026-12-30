package dev.dominiklol.brokenportals.impl.phys

import dev.dominiklol.brokenportals.impl.block.maskOpenAt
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
import net.thebrokenscript.brokencore.api.collision.OBB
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

    private const val PUSH_TOLERANCE = 1.0e-3
    private const val STEP_TOLERANCE = 1.0e-3
    private const val MOB_STEP = 0.601
    private const val SUNK_TOLERANCE = 0.05

    private const val RAY_EPS = 1.0e-4
    private const val RAY_SLACK = 0.5

    private const val MOUNT_SKIN = 1.0 / 64.0

    private fun mountedCut(box: AABB, axis: Direction.Axis): AABB = box.inflate(
        if (axis == Direction.Axis.X) MOUNT_SKIN else 0.0,
        if (axis == Direction.Axis.Y) MOUNT_SKIN else 0.0,
        if (axis == Direction.Axis.Z) MOUNT_SKIN else 0.0,
    )

    private fun farCut(box: AABB, plane: PortalPlane, entry: Int): AABB? {
        val axis = plane.axis
        val center = plane.center.get(axis)
        val lo = if (entry < 0) maxOf(center, box.min(axis)) else box.min(axis)
        val hi = if (entry > 0) minOf(center, box.max(axis)) else box.max(axis)
        if (hi <= lo) return null
        return when (axis) {
            Direction.Axis.X -> AABB(lo, box.minY, box.minZ, hi, box.maxY, box.maxZ)
            Direction.Axis.Y -> AABB(box.minX, lo, box.minZ, box.maxX, hi, box.maxZ)
            Direction.Axis.Z -> AABB(box.minX, box.minY, lo, box.maxX, box.maxY, hi)
        }
    }

    private fun behind(plane: PortalPlane, entry: Int) =
        PortalHalfSpace(plane.normal.scale(entry.toDouble()), plane.center)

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
        val surface = portal.portalPlane

        // The opening can reach into the floor, which is still needed in front of the plane. See also [cutBlock].
        val farHalfOnly = !portal.mounted || side == PortalSide.BOTH
        val physical = if (portal.mounted && portal.passThrough) portal.collisionPlane else surface

        private val physicalCustom = if (portal.mounted && customCut != null)
            customCut.move(physical.center.subtract(surface.center)) else null

        private val physicalCuts = physicalCustom?.let { PortalConvexCollision.volume(physical, it) }

        fun physicalVolume(entry: Int): List<PortalHalfSpace> {
            if (!portal.mounted) return volume(entry)
            val cuts = physicalCuts ?: PortalConvexCollision.volume(physical, extendAlongAxis(physical.box, -entry * MAX_EXTRA_DEPTH))
            return if (farHalfOnly) cuts + behind(physical, entry) else cuts
        }

        val physicalBounds = physicalCustom?.let { physical.transformedBounds(it) }

        val customVolume = if (surface.oriented && customCut != null)
            PortalConvexCollision.volume(surface, customCut) else null
        val customBounds = if (customVolume != null) surface.transformedBounds(requireNotNull(customCut)) else customCut

        val fixedBounds = if (portal.mounted) null else customBounds

        fun volume(entry: Int): List<PortalHalfSpace> {
            val cuts = bothHalves(entry)
            return if (farHalfOnly) cuts + behind(surface, entry) else cuts
        }

        fun bothHalves(entry: Int): List<PortalHalfSpace> =
            customVolume ?: PortalConvexCollision.volume(surface, extendAlongAxis(box, -entry * MAX_EXTRA_DEPTH))

        fun directionalCut(bounds: AABB, entry: Int): AABB? =
            if (farHalfOnly) farCut(bounds, surface, entry) else bounds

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

        fun cutSide(from: Vec3): Int = when (side) {
            PortalSide.FRONT -> forward
            PortalSide.BACK -> -forward
            PortalSide.BOTH -> if (surface.signedDistance(from) >= 0.0) 1 else -1
        }

        fun cutSide(entity: Entity): Int =
            if (side == PortalSide.BOTH) entrySide(entity) else cutSide(entity.eyePosition)

        fun rolls(entity: Entity): Boolean {
            val transform = partner(entity)?.let(portal::transformTo) ?: return false
            return transform.vector(Vec3(0.0, 1.0, 0.0)).y < 0.99
        }

        fun entrySide(player: Entity): Int {
            val distance = physical.signedDistance(player.eyePosition)
            val signed = if (abs(distance) > 1e-7) distance else {
                val previous = Vec3(player.xo, player.yo, player.zo).add(PortalBody.eyeOffset(player))
                physical.signedDistance(previous)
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
                    add(Vec3(entity.xo, entity.yo, entity.zo).add(PortalBody.eyeOffset(entity)))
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

    internal class MountedContact(
        val portal: PortalControllerBlockEntity,
        val query: AABB,
        private val cuts: List<PortalHalfSpace>,
    ) {

        fun excludes(parts: List<AABB>, toWorld: (Vec3) -> Vec3): Boolean {
            var touched = false

            for (part in parts) {
                val faces = PortalConvexCollision.boxFaces(part, toWorld)
                if (PortalConvexCollision.fromFaces(faces)?.intersects(query) != true) continue
                touched = true
                if (PortalConvexCollision.subtract(faces, cuts).any { it.intersects(query) }) return false
            }

            return touched
        }
    }

    private val contacts = ThreadLocal<List<MountedContact>?>()
    internal fun mountedContacts() = contacts.get()

    internal fun <T> withMountedContacts(
        entity: Entity, level: Level, query: AABB, block: () -> T,
    ): T {
        val previous = contacts.get()
        val exit = probe.get()

        val active = if (entity is Player && !entity.noPhysics && !entity.isSpectator) {
            localOpenings(level).mapNotNull { o ->
                if (!o.portal.mounted || (exit != null && exit.exit != o.surface)) return@mapNotNull null

                val bounds = o.physicalBounds ?: o.physical.worldBox.inflate(MAX_EXTRA_DEPTH)

                if (!bounds.intersects(query) || !o.routedFor(entity)) return@mapNotNull null
                val side = exit?.side ?: o.entrySide(entity)
                if (side == 0) return@mapNotNull null

                MountedContact(o.portal, query, o.physicalVolume(side))
            }
        } else emptyList()

        if (previous == null && active.isEmpty()) return block()
        contacts.set(active)

        try {
            return block()
        } finally {
            if (previous == null) contacts.remove() else contacts.set(previous)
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
            val region = if (be.portalPlane.oriented) be.portalPlane.quadBox.inflate(REACH) else box.inflate(
                if (axis == Direction.Axis.X) REACH else 0.0,
                if (axis == Direction.Axis.Y) REACH else 0.0,
                if (axis == Direction.Axis.Z) REACH else 0.0,
            )
            if (out == null) out = ArrayList(2)

            val custom = be.thicknessBox?.let { if (be.mounted) mountedCut(be.collisionBox, axis) else be.collisionBox }

            out += Opening(be, box, region, custom, axis, box.center.get(axis), be.planeForward.axisDirection.step, be.side)
        }
        return out ?: emptyList()
    }

    fun interface LocalMove {
        fun collide(motion: Vec3): Vec3
    }

    private val moving = ThreadLocal<Player?>()
    private val retainedLocal = ThreadLocal<MutableList<PortalCollisionObstacle>?>()

    @JvmStatic
    fun collide(player: Player, motion: Vec3, original: LocalMove): Vec3 {
        if (player.noPhysics || player.isSpectator || motion.lengthSqr() == 0.0 || probe.get() != null) {
            return original.collide(motion)
        }
        val previous = moving.get()
        if (previous === player) return original.collide(motion)
        val previousRetained = retainedLocal.get()
        moving.set(player)
        val retained = ArrayList<PortalCollisionObstacle>()
        retainedLocal.set(retained)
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

            collectDestinations(player, query, blockUnloaded = true, nativeSpace = true) { transform, blocks, oriented ->
                val body = if (transform == null) box else mapBox(box, transform)
                spaces.add(PortalMovement.Space(body, blocks, transform, oriented))
            }

            if (spaces.isEmpty() && retained.isEmpty()) return local

            val level = player.level()
            val obstacles = ArrayList<VoxelShape>()

            obstacles.addAll(level.getEntityCollisions(player, query))
            retained.clear()
            for (shape in level.getBlockCollisions(player, query)) obstacles.add(shape)
            if (retained.isNotEmpty()) spaces.add(PortalMovement.Space(box, emptyList(), oriented = retained))

            val border = level.worldBorder
            if (border.isInsideCloseToBorder(player, query)) obstacles.add(border.collisionShape)

            if (obstacles.isNotEmpty()) spaces.add(PortalMovement.Space(box, obstacles))
            return PortalMovement.resolve(spaces, local, motion, player.onGround(), step)
        } finally {
            moving.set(previous)
            retainedLocal.set(previousRetained)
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
        collectDestinations(player, feet, blockUnloaded = false, nativeSpace = false) { _, blocks, oriented ->
            if (blocks.any { it.bounds().maxY <= feet.maxY + 1e-7 } ||
                oriented.any { it.intersects(feet) }) return true
        }

        return false
    }

    private fun destinationBlocks(
        player: Player, query: AABB, blockUnloaded: Boolean = true,
    ): List<VoxelShape> {
        val result = ArrayList<VoxelShape>()
        collectDestinations(player, query, blockUnloaded, nativeSpace = false) { _, blocks, oriented ->
            result.addAll(blocks)
            for (obstacle in oriented) {
                obstacle.occupancy(query)?.let { result.add(Shapes.create(it)) }
            }
        }
        return result
    }

    private inline fun collectDestinations(
        player: Player, query: AABB, blockUnloaded: Boolean, nativeSpace: Boolean,
        accept: (PortalTransform?, List<VoxelShape>, List<PortalCollisionObstacle>) -> Unit,
    ) {
        if (probe.get() != null || player.isSpectator || player.noPhysics) return
        val own = player.boundingBox
        for (opening in cached(player.level()).destinations) {

            if (!opening.region.intersects(query) && !opening.region.intersects(own)) continue

            if (!opening.surface.oriented && (query.max(opening.axis) < opening.plane - MAX_EXTRA_DEPTH ||
                    query.min(opening.axis) > opening.plane + MAX_EXTRA_DEPTH)) continue

            val source = opening.portal

            if (source.isRemoved || source.exitOnly) continue
            if (source.apertureMask != null && !source.maskOpenAt(player.eyePosition, opening.surface)) continue

            val entry = opening.entrySide(player)
            if (entry == 0) continue

            val surface = opening.surface
            val cuts = if (surface.oriented) PortalConvexCollision.opening(surface, entry) else null
            val slice = if (cuts != null) query else opening.farPart(query, entry) ?: continue

            val target = opening.partner(player)

            if (target == null) {
                if (blockUnloaded && source.linkMode == PortalLinkMode.PAIR) {
                    if (cuts == null) accept(null, arrayListOf(opening.unloadedBarrier(entry)), emptyList())
                    else accept(null, emptyList(), orientedBarrier(query, cuts))
                }
                continue
            }

            val level = target.level ?: continue
            val forward = source.transformTo(target) ?: continue
            val aligned = preservesAxes(forward)
            if (!aligned && !source.orientedCollision && !source.rotateAperture && !target.rotateAperture &&
                !source.mounted && !target.mounted) continue
            val inverse = target.transformTo(source) ?: continue

            // Other exits only cut behind their plane, and everything that counts here is in front of it.
            val cutDestination = target.passThrough && !target.exitOnly && target.hasOpenAperture &&
                target.mounted && target.side != PortalSide.BOTH
            val actualAperture = surface.oriented || target.portalPlane.oriented ||
                (cutDestination && target.thicknessBox != null)
            val remote = if (aligned) mapBox(slice, forward) else mapObb(slice, forward).enclosingAabb()

            if (!loaded(level, remote)) {
                if (blockUnloaded) {
                    if (cuts == null) accept(null, arrayListOf(opening.unloadedBarrier(entry)), emptyList())
                    else accept(null, emptyList(), orientedBarrier(query, cuts))
                }
                continue
            }

            if (actualAperture) {
                val obstacleCuts = cuts ?: PortalConvexCollision.opening(surface, entry)
                val destinationPlane = target.portalPlane
                val destEntry = if (forward.vector(surface.normal.scale(entry.toDouble())).dot(destinationPlane.normal) >= 0.0) 1 else -1
                val destCuts = PortalConvexCollision.opening(destinationPlane, destEntry).map { (val normal, val point) ->
                    PortalHalfSpace(inverse.vector(normal), inverse.point(point))
                }
                val allCuts = obstacleCuts + destCuts

                val exitBox = if (target.mounted && target.thicknessBox != null) mountedCut(target.collisionBox, destinationPlane.axis) else target.collisionBox

                val exitCuts = if (cutDestination && destinationPlane.transformedBounds(exitBox).intersects(remote)) {
                    PortalConvexCollision.volume(destinationPlane, exitBox).map { (val normal, val point) ->
                        PortalHalfSpace(inverse.vector(normal), inverse.point(point))
                    }
                } else null

                val obstacles = ArrayList<PortalCollisionObstacle>()
                for (shape in level.getBlockCollisions(null, remote)) {
                    for (part in shape.toAabbs()) {
                        if (!part.intersects(remote)) continue
                        val faces = allCuts.fold(PortalConvexCollision.boxFaces(part, inverse::point), PortalConvexCollision::clip)

                        if (faces.isEmpty()) continue

                        if (exitCuts != null) {
                            PortalConvexCollision.subtract(faces, exitCuts).filterTo(obstacles) { it.intersects(query) }
                        } else {
                            val obstacle = PortalConvexCollision.fromFaces(faces) ?: continue
                            if (obstacle.intersects(query)) obstacles.add(obstacle)
                        }
                    }
                }
                if (obstacles.isNotEmpty()) accept(null, emptyList(), obstacles)
                continue
            }

            if (!aligned) {
                val obstacles = ArrayList<PortalCollisionObstacle>()
                for (shape in level.getBlockCollisions(null, remote)) {
                    for (part in shape.toAabbs()) {
                        if (!part.intersects(remote)) continue
                        val obstacle = PortalOrientedCollision(mapObb(part, inverse), slice)
                        if (obstacle.intersects(slice)) obstacles.add(obstacle)
                    }
                }
                if (obstacles.isNotEmpty()) accept(null, emptyList(), obstacles)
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
            if (blocks.isNotEmpty()) accept(forward, blocks, emptyList())
        }
    }

    private fun orientedBarrier(query: AABB, cuts: List<PortalHalfSpace>): List<PortalCollisionObstacle> {
        val faces = cuts.fold(PortalConvexCollision.boxFaces(query), PortalConvexCollision::clip)
        return listOfNotNull(PortalConvexCollision.fromFaces(faces))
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

    private fun mapObb(box: AABB, transform: PortalTransform): OBB =
        OBB(box.move(transform.point(box.center).subtract(box.center)), transform.rotationQuaternionDouble())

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

        var motion: Motion? = null
        var result = shape
        for (o in openings) {
            if (o.fixedBounds != null) {
                if (!o.fixedBounds.intersects(query) || !o.routedFor(entity)) continue
                val m = motion ?: Motion.of(entity, query).also { motion = it }
                if (!passingThrough(o, m, entity) && !alreadyInside(m, pos, shape)) continue
                result = fixedCustomShape(o, pos, result, query, o.cutSide(entity), entity)
                if (result.isEmpty) return result
                continue
            }
            if (o.surface.oriented) {

                if ((o.physicalBounds ?: o.customBounds)?.intersects(query) == false) continue

                if (!o.routedFor(entity)) continue

                val entry = if (o.portal.mounted || o.side == PortalSide.BOTH) {
                    o.entrySide(entity)
                } else {
                    if (!o.portal.acceptsFrom(entity.eyePosition, CLOSED_SIDE_TOLERANCE)) continue
                    o.cutSide(entity)
                }

                if (entry == 0) continue

                result = orientedLocalShape(o, pos, result, query, entry, entity)
                if (result.isEmpty) return result
                continue
            }
            if (o.customCut == null && !o.behindPlane(pos)) continue
            val m = motion ?: Motion.of(entity, query).also { motion = it }
            if (!inOpening(o, m) || !o.routedFor(entity)) continue
            val entry = if (o.side == PortalSide.BOTH || (entity is Player && !entity.noPhysics)) o.entrySide(entity) else 0
            if (o.customCut != null && !entity.noPhysics && entity is Player && entry == 0) continue
            val cut = o.customCut ?: if (entry != 0) {
                o.extendAlongAxis(o.box, -entry * MAX_EXTRA_DEPTH)
            } else {
                val depth = (m.path.max(o.axis) - m.path.min(o.axis)) -
                    (m.own.max(o.axis) - m.own.min(o.axis))
                o.tunnel(depth.coerceIn(0.0, MAX_EXTRA_DEPTH))
            }
            val from = if (entry != 0) entry else o.cutSide(entity)
            result = cutBlock(o, pos, result, query, entity) { part, front ->
                val box = if (front) cut else o.directionalCut(cut, from)
                if (box == null) part else subtract(part, box, pos)
            }
            if (result.isEmpty) return result
        }
        return result
    }

    @JvmStatic
    fun stuckInColumn(player: Player, pos: BlockPos): Boolean {
        val level = player.level()
        if (localOpenings(level).isEmpty()) return true
        val body = player.boundingBox.deflate(PUSH_TOLERANCE)
        val x = pos.x.toDouble()
        val z = pos.z.toDouble()
        val column = AABB(x, body.minY, z, x + 1.0, body.maxY, z + 1.0)
        if (!body.intersects(column)) return true
        return level.collidesWithSuffocatingBlock(player, body.intersect(column))
    }

    private inline fun cutBlock(
        o: Opening, pos: BlockPos, shape: VoxelShape, query: AABB, entity: Entity, cut: (VoxelShape, Boolean) -> VoxelShape,
    ): VoxelShape {
        if (o.portal.mounted || PortalBody.up(entity).y < 0.99) return cut(shape, false)
        val probing = probe.get() != null
        val body = if (probing) query else entity.boundingBox
        val reach = body.minY + entity.maxUpStep() + STEP_TOLERANCE

        val [ground, obstacles] = shape.toAabbs().partition {
            val part = it.move(pos)

            part.maxY <= reach && (probing || part.maxY - body.minY < SUNK_TOLERANCE || !part.intersects(body.deflate(PUSH_TOLERANCE)))
        }

        if (obstacles.isEmpty() || (probing && o.rolls(entity))) return cut(shape, false)
        if (ground.isEmpty()) return cut(shape, true)
        return Shapes.or(cut(joined(ground), false), cut(joined(obstacles), true))
    }

    private fun joined(parts: List<AABB>): VoxelShape =
        parts.fold(Shapes.empty()) { shape, part -> Shapes.or(shape, Shapes.create(part)) }

    private fun passingThrough(o: Opening, m: Motion, entity: Entity): Boolean {
        if (m.eyes.any { o.portal.acceptsFrom(it, CLOSED_SIDE_TOLERANCE) && o.surface.containsLaterally(it, CENTER_TOLERANCE) }) {
            return true
        }
        if (entity is Player) return false
        val inLine = o.surface.containsLaterally(m.own.center, CENTER_TOLERANCE) ||
            o.surface.containsLaterally(m.old.center, CENTER_TOLERANCE) ||
            o.surface.containsLaterally(m.path.center, CENTER_TOLERANCE)
        return inLine && m.eyes.any { o.portal.acceptsFrom(it, CLOSED_SIDE_TOLERANCE) }
    }

    private fun alreadyInside(m: Motion, pos: BlockPos, shape: VoxelShape): Boolean {
        val body = m.own.deflate(PUSH_TOLERANCE)
        return shape.toAabbs().any { it.move(pos).intersects(body) }
    }

    private fun fixedCustomShape(
        opening: Opening, pos: BlockPos, shape: VoxelShape, query: AABB, entry: Int, entity: Entity,
    ): VoxelShape {
        return cutBlock(opening, pos, shape, query, entity) { part, front ->
            if (opening.surface.oriented) {
                val cuts = if (front || entry == 0) requireNotNull(opening.customVolume) else opening.volume(entry)
                subtractOriented(pos, part, query, cuts, entity)
            } else {
                val custom = requireNotNull(opening.customCut)
                val box = if (front || entry == 0) custom else opening.directionalCut(custom, entry)
                if (box == null) part else subtract(part, box, pos)
            }
        }
    }

    private fun exitShape(p: Probe, entity: Entity, pos: BlockPos, shape: VoxelShape, query: AABB): VoxelShape {
        val opening = localOpenings(p.level).firstOrNull {
            it.surface == p.exit && it.routedFor(entity)
        } ?: return shape

        if (opening.fixedBounds != null) return fixedCustomShape(opening, pos, shape, query, p.side, entity)
        if (p.side == 0) return shape
        if (opening.surface.oriented) return orientedLocalShape(opening, pos, shape, query, p.side, entity)
        val box = opening.customCut ?: opening.box
        if (!query.intersects(box)) return shape
        return cutBlock(opening, pos, shape, query, entity) { part, front ->
            val cut = if (front || (opening.customCut != null && !opening.farHalfOnly)) box else farCut(box, opening.surface, p.side)
            if (cut == null) part else subtract(part, cut, pos)
        }
    }

    private fun orientedLocalShape(
        opening: Opening, pos: BlockPos, shape: VoxelShape, query: AABB, entry: Int, entity: Entity,
    ): VoxelShape {
        val plane = opening.physical
        if ((opening.physicalBounds ?: opening.customBounds)?.intersects(query) == false) return shape
        if (opening.customCut == null && !plane.worldBox.inflate(MAX_EXTRA_DEPTH + REACH).intersects(query)) return shape
        val cuts = if (!opening.portal.mounted || probe.get() == null || opening.customCut != null || opening.farHalfOnly) opening.physicalVolume(entry)
        else opening.physicalVolume(entry) + PortalHalfSpace(plane.normal.scale(entry.toDouble()), plane.center)
        return cutBlock(opening, pos, shape, query, entity) { part, front ->
            subtractOriented(pos, part, query, if (front) opening.bothHalves(entry) else cuts, entity)
        }
    }

    private fun subtractOriented(
        pos: BlockPos, shape: VoxelShape, query: AABB, cuts: List<PortalHalfSpace>, entity: Entity?,
    ): VoxelShape {
        val offset = Vec3(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
        val retained = if (entity != null && moving.get() === entity && probe.get() == null) retainedLocal.get() else null
        val parts = ArrayList<PortalConvexCollision>()
        var changed = false

        for (part in shape.toAabbs()) {
            val faces = PortalConvexCollision.boxFaces(part.move(offset))
            val intersection = cuts.fold(faces, PortalConvexCollision::clip)
            val removed = PortalConvexCollision.fromFaces(intersection)
            if (removed == null || !removed.intersects(query)) {
                PortalConvexCollision.fromFaces(faces)?.let(parts::add)
                continue
            }
            changed = true
            parts.addAll(PortalConvexCollision.subtract(faces, cuts))
        }

        if (!changed) return shape

        if (retained != null) {
            retained.addAll(parts.filter { it.intersects(query) })
            return Shapes.empty()
        }
        var result = Shapes.empty()

        for (part in parts) {
            val occupancy = part.occupancy(query) ?: continue
            result = Shapes.or(result, Shapes.create(occupancy.move(offset.scale(-1.0))))
        }
        return result
    }

    @JvmStatic
    fun rayShape(entity: Entity, pos: BlockPos, shape: VoxelShape, from: Vec3, to: Vec3): VoxelShape {
        if (shape.isEmpty) return shape
        val openings = localOpenings(entity.level())
        if (openings.isEmpty()) return shape

        var result = shape

        for (o in openings) {
            if (!o.surface.oriented && o.customCut == null && !o.behindPlane(pos)) continue
            val cut = rayCut(o, from, to) ?: continue
            if (!o.routedFor(entity)) continue
            if (o.fixedBounds != null && !aimedThrough(o, from, to) && !startsInside(from, pos, shape)) continue
            result = subtract(result, cut, pos)
            if (result.isEmpty) return result
        }

        return result
    }

    private fun aimedThrough(o: Opening, from: Vec3, to: Vec3): Boolean {
        val travel = to.subtract(from)
        val speed = travel.dot(o.surface.normal)
        if (abs(speed) < 1e-12) return false
        val t = -o.surface.signedDistance(from) / speed
        if (!o.surface.containsLaterally(from.add(travel.scale(t)))) return false
        return t <= 0.0 || o.portal.acceptsFrom(from, RAY_EPS)
    }

    private fun startsInside(from: Vec3, pos: BlockPos, shape: VoxelShape): Boolean =
        shape.toAabbs().any { it.move(pos).contains(from) }

    private fun rayCut(o: Opening, from: Vec3, to: Vec3): AABB? {
        val rayBox = AABB(from, to)
        if (o.fixedBounds != null) {
            if (!rayBox.inflate(RAY_EPS).intersects(o.fixedBounds)) return null
            return if (o.surface.oriented) rayInterval(o.volume(o.cutSide(from)), from, to)
            else o.directionalCut(requireNotNull(o.customCut), o.cutSide(from))
        }
        if (o.surface.oriented) return orientedRayCut(o, from, to)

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

        o.customCut?.let { return o.directionalCut(it, s * o.forward) }
        val depth = (max(0.0, -sb) + RAY_SLACK).coerceAtMost(MAX_EXTRA_DEPTH)
        val halfThickness = (o.box.max(o.axis) - o.box.min(o.axis)) / 2.0
        val cut = o.extendAlongAxis(o.box, -s * o.forward * (depth - halfThickness).coerceAtLeast(0.0))
        return o.directionalCut(cut, s * o.forward)
    }

    private fun orientedRayCut(o: Opening, from: Vec3, to: Vec3): AABB? {
        val surface = o.surface
        if (!o.portal.acceptsFrom(from, RAY_EPS)) return null
        val distance = surface.signedDistance(from)
        val entry = if (distance >= 0.0) 1 else -1
        val travel = to.subtract(from)
        if (travel.dot(surface.normal) * entry >= 0.0) return null
        return rayInterval(o.volume(entry), from, to)
    }

    private fun rayInterval(cuts: List<PortalHalfSpace>, from: Vec3, to: Vec3): AABB? {
        val travel = to.subtract(from)
        var lo = 0.0
        var hi = 1.0
        for (cut in cuts) {
            val a = cut.distance(from)
            val delta = cut.normal.dot(travel)
            if (abs(delta) < 1e-12) {
                if (a > 0.0) return null
                continue
            }
            val t = -a / delta
            if (delta > 0.0) hi = minOf(hi, t) else lo = maxOf(lo, t)
            if (lo >= hi) return null
        }

        return AABB(from.lerp(to, lo), from.lerp(to, hi)).inflate(RAY_EPS)
    }

    private fun apertureCut(portal: PortalControllerBlockEntity, origin: Vec3): AABB? {
        val plane = portal.portalPlane
        if (portal.mounted && portal.side != PortalSide.BOTH) return portal.collisionBox
        val forward = portal.planeForward.axisDirection.step
        val entry = when (portal.side) {
            PortalSide.FRONT -> forward
            PortalSide.BACK -> -forward
            PortalSide.BOTH -> if (plane.signedDistance(origin) >= 0.0) 1 else -1
        }
        return farCut(portal.collisionBox, plane, entry)
    }

    internal fun apertureShape(
        portal: PortalControllerBlockEntity, pos: BlockPos, shape: VoxelShape, query: AABB,
    ): VoxelShape {
        if (shape.isEmpty || !portal.passThrough || portal.exitOnly || !portal.hasOpenAperture) return shape
        val plane = portal.portalPlane
        val half = apertureCut(portal, query.center)

        fun cut(part: VoxelShape, bounds: AABB?): VoxelShape = when {
            bounds == null || part.isEmpty -> part
            plane.oriented -> subtractOriented(pos, part, query, PortalConvexCollision.volume(plane, bounds), null)
            else -> subtract(part, bounds, pos)
        }

        if (portal.mounted) return cut(shape, half)
        val [ground, obstacles] = shape.toAabbs().partition { it.maxY + pos.y <= query.minY + MOB_STEP }
        return Shapes.or(cut(joined(ground), half), cut(joined(obstacles), portal.collisionBox))
    }

    internal fun apertureRayShape(
        portal: PortalControllerBlockEntity, pos: BlockPos, shape: VoxelShape, from: Vec3, to: Vec3,
    ): VoxelShape {
        if (shape.isEmpty || !portal.passThrough || portal.exitOnly || !portal.hasOpenAperture) return shape
        val plane = portal.portalPlane
        val bounds = apertureCut(portal, from) ?: return shape
        if (!plane.oriented) return subtract(shape, bounds, pos)
        val cut = rayInterval(PortalConvexCollision.volume(plane, bounds), from, to) ?: return shape
        return subtract(shape, cut, pos)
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
            if (o.fixedBounds != null || o.side == PortalSide.BOTH) continue
            if (!o.surface.containsLaterally(eye, CENTER_TOLERANCE) || !o.routedFor(entity)) continue
            if (!o.portal.maskOpenAt(eye, o.surface)) continue
            val d = o.openSide(o.surface.toLocal(eye).get(o.axis))

            val depth = o.customCut?.let {
                val far = if (o.side == PortalSide.FRONT) -o.forward else o.forward
                (if (far > 0) it.max(o.axis) - o.plane else o.plane - it.min(o.axis)).coerceAtLeast(0.0)
            } ?: ((o.box.max(o.axis) - o.box.min(o.axis)) / 2.0 + MAX_EXTRA_DEPTH)

            if (d > -STUCK_DEPTH || d < -depth) continue

            return history.lastOrNull { o.openSide(o.surface.toLocal(it).get(o.axis)) > 0.0 } ?: continue
        }
        return null
    }

    private fun inOpening(o: Opening, m: Motion): Boolean {
        if (o.fixedBounds != null) return m.path.intersects(o.fixedBounds)
        if (o.surface.oriented) return m.path.intersects(o.customBounds ?: o.region) &&
            m.eyes.any { o.portal.acceptsFrom(it, CLOSED_SIDE_TOLERANCE) && o.surface.containsLaterally(it, CENTER_TOLERANCE) }
        if (!m.path.intersects(o.customCut ?: o.region)) return false
        if (o.customCut != null) {

            val eye = m.eyes.first()

            return laterallyInside(o, eye, 0.0) && o.accepts(eye.get(o.axis))
        }

        if (m.eyes.none { laterallyInside(o, it) } && !laterallyInside(o, m.own.center) &&
            !laterallyInside(o, m.old.center) && !laterallyInside(o, m.path.center)) {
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