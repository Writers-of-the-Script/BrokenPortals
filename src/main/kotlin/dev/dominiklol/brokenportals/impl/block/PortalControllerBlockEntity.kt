package dev.dominiklol.brokenportals.impl.block

import dev.dominiklol.brokenportals.impl.phys.PortalBody
import dev.dominiklol.brokenportals.api.*
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.api.phys.CornerBB
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.action.PortalMotion
import dev.dominiklol.brokenportals.impl.action.PortalMotions
import dev.dominiklol.brokenportals.impl.client.light.PortalLight
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelStraddle
import dev.dominiklol.brokenportals.impl.compat.sable.SablePortalMount
import dev.dominiklol.brokenportals.impl.data.PortalSnap
import dev.dominiklol.brokenportals.impl.handling.PortalCrossings
import dev.dominiklol.brokenportals.impl.phys.PortalCollision
import dev.dominiklol.brokenportals.impl.phys.PortalFling
import dev.dominiklol.brokenportals.impl.registry.BPBlocks
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.dominiklol.brokenportals.impl.routing.PortalMigration
import dev.dominiklol.brokenportals.impl.server.PortalExitSpot
import dev.dominiklol.brokenportals.impl.server.PortalMobAi
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.HolderLookup
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.RelativeMovement
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.portal.DimensionTransition
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.network.PacketSender
import java.util.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class PortalControllerBlockEntity(type: BlockEntityType<*>, pos: BlockPos, state: BlockState) :
    BlockEntity(type, pos, state) {

    internal var apertureMask: PortalMask? = null

    var portalName: String = ""
        internal set(value) {
            field = value.trim().take(MAX_NAME_LENGTH).trimEnd()
        }

    var bb = CornerBB(BlockPos.ZERO, BlockPos.ZERO)

    internal val migration = PortalMigration()

    var linked: BlockPos? = null
        set(value) {
            if (field == value) return
            field = value
            migration.linkChanged(this)
            if (value != null) mirror = false
            if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    var linkMode = PortalLinkMode.PAIR
        set(value) {
            if (field == value) return
            field = value
            if (value != PortalLinkMode.PAIR) mirror = false
            if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    internal val canMirror: Boolean get() = linked == null && linkMode == PortalLinkMode.PAIR

    var mirror: Boolean = false
        set(value) {
            val mirrored = value && canMirror
            if (field == mirrored) return
            field = mirrored
            if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    var linkedDim: ResourceKey<Level>? = null
        set(value) {
            if (field == value) return
            field = value
            migration.linkChanged(this)
            if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    internal var afterRenderWrite: UUID? = null

    var noRender: Boolean = false
        set(value) {
            if (field == value) return
            afterRenderWrite = null
            field = value
            if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    var boxReady = false

    internal var afterEntryWrite: UUID? = null

    var exitOnly: Boolean = false
        set(value) {
            if (field == value) return
            afterEntryWrite = null
            field = value
            if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    var side: PortalSide = PortalSide.BOTH

    var obbRotation: PortalRotation = PortalRotation()
        set(value) {
            val next = PortalRotation(value.pitch.takeIf { it.isFinite() } ?: 0f,
                value.yaw.takeIf { it.isFinite() } ?: 0f, value.roll.takeIf { it.isFinite() } ?: 0f)
            if (field == next) return
            field = next
            if (next.pitch != 0f || next.yaw != 0f) rotateAperture = true
            rotationChanged()
        }

    var roll: Float
        get() = obbRotation.roll
        set(value) {
            obbRotation = obbRotation.copy(roll = value)
        }

    var passThrough: Boolean = false

    var orientedCollision: Boolean = false

    var rotateAperture: Boolean = false
        set(value) {
            val next = value || obbRotation.pitch != 0f || obbRotation.yaw != 0f
            if (field == next) return
            field = next
            if (next) orientedCollision = true
            rotationChanged()
        }

    private fun rotationChanged() {
        geometry = null
        transformCache = null
        level?.let(PortalCollision::invalidateGeometry)

        if (!animating) {
            if (level?.isClientSide == true) ClientPortalRegistry.invalidate()
            else if (level != null) PortalCrossings.invalidate()
        }

        if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
    }

    var thicknessBox: PortalThicknessBox? = null

    val collisionBox: AABB
        get() = thicknessBox?.worldBox(orientation, portalPlane.center) ?: portalBox

    var gunColor: Int = -1

    val isGunPortal: Boolean get() = gunColor >= 0

    val shouldRender: Boolean get() = !noRender && !exitOnly && hasOpenAperture

    var shape: PortalShape? = null
        set(value) {
            val changed = field != value
            field = value
            if (value == null) boxReady = false
            if (changed && level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    var noSelfRender: Boolean = false

    var mobVision: Boolean = false

    var interpolateGeometry: Boolean = false

    var deepView: Boolean = false

    var noFog: Boolean = false

    val hasFixedShape: Boolean get() = shape != null

    internal val isInfinite: Boolean get() = shape?.infinite == true

    val linkedOffset: BlockPos? get() = linked?.let { orientation.toWorld(it) }
    val linkedPos: BlockPos? get() = linkedOffset?.let { blockPos.offset(it) }

    val targetDim: ResourceKey<Level>? get() = linkedDim ?: level?.dimension()

    val isCrossDimension: Boolean get() = linkedDim != null && linkedDim != level?.dimension()

    fun partner(server: MinecraftServer? = level?.server): PortalControllerBlockEntity? {
        val self = level ?: return null
        val pos = linkedPos ?: return null
        val dim = targetDim ?: return null
        val target: Level = if (dim == self.dimension()) self else server?.getLevel(dim) ?: return null
        if (!target.isLoaded(pos)) return null
        val other = target.getBlockEntity(pos) as? PortalControllerBlockEntity ?: return null
        if (!PortalRoutes.matches(this, other)) return null
        return other
    }

    fun acceptsFrom(p: Vec3, tolerance: Double = 0.0): Boolean {
        if (!hasOpenAperture) return false
        if (side == PortalSide.BOTH) return true
        val d = portalPlane.signedDistance(p) * planeForward.axisDirection.step
        return if (side == PortalSide.FRONT) d > -tolerance else d < tolerance
    }

    internal var sizeOffset: Vec3 = Vec3.ZERO
        set(value) {
            if (field == value) return
            field = value
            level?.let(PortalCollision::invalidateGeometry)
            if (!animating && level?.isClientSide == false) PortalCrossings.invalidate()
            if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    internal val effectiveSize: Vec3?
        get() = shape?.takeUnless { it.infinite }?.let { (val width, val height) ->
            Vec3(
                (width + sizeOffset.x).coerceAtLeast(0.0),
                (height + sizeOffset.y).coerceAtLeast(0.0), 0.0
            )
        }

    internal val hasOpenAperture: Boolean
        get() = shape?.let { (val width, val height, val infinite) ->
            infinite || (width + sizeOffset.x > 0.0 && height + sizeOffset.y > 0.0)
        } ?: true

    private fun effectiveLocalBox(o: PortalOrientation): AABB {
        val configured = shape ?: return bb.aabb
        if (configured.infinite || sizeOffset == Vec3.ZERO) return configured.localBox(o)
        val size = effectiveSize ?: return configured.localBox(o)
        return configured.localBox(o, size.x, size.y)
    }

    val localAabb: AABB get() = effectiveLocalBox(orientation)

    internal val nominalLocalBox: AABB get() = shape?.localBox(orientation) ?: bb.aabb

    internal fun nominalAperturesMatch(other: PortalControllerBlockEntity): Boolean =
        PortalTransform.sameApertureSize(
            nominalLocalBox, orientation, portalAxis,
            other.nominalLocalBox, other.orientation, other.portalAxis,
        )

    internal fun hasIndependentSize(other: PortalControllerBlockEntity): Boolean =
        (sizeOffset != Vec3.ZERO || other.sizeOffset != Vec3.ZERO) && nominalAperturesMatch(other) &&
            !PortalTransform.sameApertureSize(
                portalBox, orientation, portalAxis, other.portalBox, other.orientation, other.portalAxis,
            )

    var shift: Vec3 = Vec3.ZERO
        set(value) {
            val next = clampShift(value)
            if (field == next) return
            field = next
            if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    val layers: MutableList<PortalMotion> = ArrayList()
    internal var motionDiscontinuity = 0
    internal var baseRoll: Double = 0.0
    internal var baseTilt: Vec3 = Vec3.ZERO
    internal var baseShift: Vec3 = Vec3.ZERO
    internal var baseSize: Vec3? = null
    internal val contributions = HashMap<Long, PortalMotions.Contribution>()

    val animating: Boolean get() = layers.isNotEmpty()

    val boxSize: BlockPos get() = bb.a.subtract(bb.b)

    val sizeDescription: String
        get() = shape?.let { (val thickness, val infinite) ->
            if (infinite) "infinite x %.2f".format(thickness)
            else {
                val size = effectiveSize!!
                "%.2f x %.2f x %.2f (fixed)".format(size.x, size.y, thickness)
            }
        } ?: boxSize.toShortString()

    var planeOffset: Double = 0.0
        set(value) {
            val next = value.coerceIn(-MAX_PLANE_OFFSET, MAX_PLANE_OFFSET)
            if (field == next) return
            field = next
            if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
        }

    @JvmRecord
    private data class Geometry(
        val state: BlockState,
        val shape: PortalShape?,
        val sizeOffset: Vec3,
        val a: BlockPos,
        val b: BlockPos,
        val shift: Vec3,
        val planeOffset: Double,
        val orientation: PortalOrientation,
        val worldAabb: AABB,
        val axis: Direction.Axis,
        val forward: Direction,
        val portalBox: AABB,
        val plane: PortalPlane,
    )

    private var geometry: Geometry? = null
    private var mount: SablePortalMount? = null
    internal val controllerCenter get() = mount?.pose?.center ?: blockPos.center
    internal val mounted get() = mount != null

    // Sable solves player contacts at the logical pose, even between render frames.
    internal val collisionPlane: PortalPlane
        get() {
            (val pose, val current) = mount ?: return portalPlane
            val plane = portalPlane
            if (pose == current) return plane
            val center = current.world(pose.offset(plane.center))
            val local = if (rotateAperture && obbRotation != PortalRotation()) obbRotation.frame(orientation) else null
            return PortalPlane(plane.box.move(center.subtract(plane.center)), plane.axis, current.compose(local))
        }

    internal val dynamicGeometry get() = mounted || animating
    internal var previousMountedPlane: PortalPlane? = null
        private set
    private var mountTick = Long.MIN_VALUE

    internal fun localVector(world: Vec3) = mount?.pose?.axes?.inverse(world) ?: world
    internal fun worldVector(local: Vec3) = mount?.pose?.axes?.vector(local) ?: local

    internal fun refreshMount(level: Level) {
        if (!level.isClientSide && mountTick == level.gameTime) return
        val next = SablePortalMount.sample(level, blockPos)
        val changedHost = mounted != (next != null)
        if (!level.isClientSide) {
            previousMountedPlane =
                if (mounted && !changedHost && mountTick == level.gameTime - 1L) portalPlane else null
            mountTick = level.gameTime
        }
        if (mount == next) return
        mount = next
        geometry = null
        transformCache = null
        PortalCollision.invalidateGeometry(level)
        if (changedHost) {
            previousMountedPlane = null
            if (level.isClientSide) {
                if (mounted) PortalMotions.track(this)
                ClientPortalRegistry.invalidate()
                PortalRenderer.controllerChanged(this)
            } else PortalCrossings.invalidate()
        }
    }

    internal fun relativeStart(from: Vec3): Vec3 =
        previousMountedPlane?.let { PortalMotions.carryPoint(from, it, portalPlane) } ?: from


    private fun geometry(): Geometry {
        val state = blockState
        val s = shift

        /*
         * needs to be full identity comparison, otherwise cache doesn't invalidate on portal controller edit
         */
        geometry?.let { g ->
            if (g.state === state && g.shape == shape && g.sizeOffset == sizeOffset &&
                g.a == bb.a && g.b == bb.b &&
                g.shift == s && g.planeOffset == planeOffset
            ) return g
        }

        val o = PortalOrientation.of(state)
        var box = effectiveLocalBox(o).move(blockPos)
        if (s != Vec3.ZERO) box = box.move(worldShift(o, s))

        val axis = if (shape != null) o.front.axis else thinnestAxis(box, o.front.axis)
        val forward = if (o.front.axis == axis) o.front
        else Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE)
        val localBox = if (planeOffset == 0.0) box
        else box.move(forward.stepX * planeOffset, forward.stepY * planeOffset, forward.stepZ * planeOffset)

        val localFrame = if (rotateAperture && obbRotation != PortalRotation()) obbRotation.frame(o) else null
        val pose = mount?.pose
        val portalBox = if (pose == null) localBox else {
            val center = pose.world(localBox.center.subtract(blockPos.center))
            localBox.move(center.subtract(localBox.center))
        }
        val frame = pose?.compose(localFrame) ?: localFrame
        val plane = PortalPlane(portalBox, axis, frame)
        return Geometry(
            state, shape, sizeOffset, bb.a, bb.b, s, planeOffset, o,
            if (frame == null) box else plane.worldBox, axis, forward, portalBox, plane
        ).also { geometry = it }
    }

    private fun worldShift(o: PortalOrientation, s: Vec3): Vec3 {
        val r = o.right
        val t = o.top
        val f = o.front
        return Vec3(
            r.x * s.x + t.stepX * s.y + f.stepX * s.z,
            r.y * s.x + t.stepY * s.y + f.stepY * s.z,
            r.z * s.x + t.stepZ * s.y + f.stepZ * s.z,
        )
    }

    private fun thinnestAxis(box: AABB, fallback: Direction.Axis): Direction.Axis {
        val x = box.xsize
        val y = box.ysize
        val z = box.zsize
        val min = minOf(x, y, z)
        val ties = (if (x == min) 1 else 0) + (if (y == min) 1 else 0) + (if (z == min) 1 else 0)
        if (ties != 1) return fallback
        return when (min) {
            x -> Direction.Axis.X
            y -> Direction.Axis.Y
            else -> Direction.Axis.Z
        }
    }

    val orientation: PortalOrientation get() = geometry().orientation
    val worldAabb: AABB get() = geometry().worldAabb
    val planeForward: Direction get() = geometry().forward
    val portalAxis: Direction.Axis get() = geometry().axis
    val portalBox: AABB get() = geometry().portalBox
    val portalPlane: PortalPlane get() = geometry().plane

    @JvmRecord
    private data class TransformCache(
        val other: PortalControllerBlockEntity,
        val self: Geometry,
        val otherGeometry: Geometry,
        val result: PortalTransform?,
    )

    private var transformCache: TransformCache? = null

    fun transformTo(other: PortalControllerBlockEntity): PortalTransform? {
        val g = geometry()
        val og = other.geometry()

        transformCache?.let { (val other1 = other, val self, val otherGeometry, val result) ->
            if (other1 === other && self === g && otherGeometry === og) return result
        }

        val result = PortalTransform.betweenOriented(
            g.portalBox, g.orientation, obbRotation,
            og.portalBox, og.orientation, other.obbRotation, g.axis, og.axis,
            allowUnequalApertures = hasIndependentSize(other),
            mountA = mount, mountB = other.mount,
        )

        transformCache = TransformCache(other, g, og, result)
        return result
    }

    fun reorient(newState: BlockState) {
        val level = level ?: return
        val worldLink = linkedOffset
        level.setBlock(blockPos, newState, Block.UPDATE_ALL)
        linked = worldLink?.let { PortalOrientation.of(newState).toCanonical(it) }
        markChanged()
        if (!level.isClientSide) PortalCrossings.invalidate()
    }

    internal fun keepFrameForInterpolation(): Boolean {
        if (!rotateAperture || obbRotation.pitch != 0f || obbRotation.yaw != 0f || roll == 0f) return false

        if (animating || layers.isNotEmpty() || contributions.isNotEmpty()) return false

        if (!interpolateGeometry && partner()?.interpolateGeometry != true) return false

        rotateAperture = false

        return true
    }

    fun serverTick(level: ServerLevel) {
        if (!boxReady || (level.gameTime + blockPos.asLong()) % BOX_REFRESH_TICKS == 0L) refreshBox()

        if (mounted || (level.gameTime + blockPos.asLong()) % 20L == 0L) refreshMount(level)
        if (mounted) PortalRoutes.rememberShip(level.server, this)

        if ((level.gameTime + blockPos.asLong()) % 20L == 0L && keepFrameForInterpolation()) {
            PortalCrossings.invalidate()
            markChanged()
        }

        PortalMotions.serverTick(this, level)

        PortalCrossings.tick(level)

        if (exitOnly) return
        val linked = partner(level.server) ?: return
        if (linked.mounted) linked.level?.let { linked.refreshMount(it) }
        val forward = transformTo(linked) ?: return
        if (linked.transformTo(this) == null) return

        SubLevelStraddle.tick(level, this, linked, forward)
    }

    internal fun crossingStart(from: Vec3, to: Vec3, relative: Boolean = true): Vec3? {
        if (exitOnly) return null

        val start = if (relative) relativeStart(from) else from

        if (mounted && portalPlane.signedDistance(start) == 0.0 && portalPlane.signedDistance(to) < 0.0) {
            val prior = start.add(portalPlane.normal.scale(1e-7))

            return prior.takeIf { acceptsFrom(it) }
        }

        return start.takeIf { acceptsFrom(it) }
    }

    internal fun teleportCrossing(entity: Entity, level: ServerLevel, from: Vec3): Boolean {
        val linked = partner(level.server) ?: return false
        val transform = transformTo(linked) ?: return false
        if (linked.transformTo(this) == null) return false
        val dest = linked.level as? ServerLevel ?: return false
        val offset = PortalBody.crossOffset(entity)
        val now = entity.position().add(offset)
        val crossing = portalPlane.crossingFraction(from, now) ?: return false

        when (PortalApi.teleportDecision(entity, this, linked, portalPlane.entryFace(now))) {

            TeleportDecision.ALLOW -> Unit

            TeleportDecision.REJECT -> return false

            TeleportDecision.STOP_AT_PLANE -> {
                val side = if (portalPlane.signedDistance(from) >= 0.0) 1 else -1
                PortalTeleport.clampToPlane(entity, portalPlane, side, offset)
                entity.hurtMarked = true
                return true
            }
        }

        val mapped = PortalTeleport.map(entity, transform)
        val exit = linked.portalPlane
        val side = PortalExitSpot.sideFor(
            this, linked, transform,
            PortalExitSpot.sideOf(exit, transform.point(now), transform.vector(now.subtract(from)))
        )

        (val pos, val yaw, val pitch, val motion) = if (entity is Projectile) {
            mapped.copy(pos = transform.point(entity.position()), motion = mapped.motion)
        } else {
            val spot = PortalTeleport.findExitPlacement(
                dest,
                entity,
                mapped.pos,
                exit,
                side,
                allowOutsideAperture = hasIndependentSize(linked)
            )
                ?: run {
                    if (!mounted) return false
                    val entry = if (portalPlane.signedDistance(from) >= 0.0) 1 else -1
                    PortalTeleport.clampToPlane(entity, portalPlane, entry, offset)
                    entity.hurtMarked = true
                    return true
                }
            mapped.copy(pos = spot, motion = PortalFling.exitVelocity(entity, mapped.motion, exit, side))
        }

        if (dest !== level) {
            entity.changeDimension(
                DimensionTransition(dest, pos, motion, yaw, pitch, DimensionTransition.DO_NOTHING)
            )?.let {
                it.fallDistance = 0f
                it.hurtMarked = true
                PortalApi.fireTeleported(it, this, linked)
            }
            return true
        }

        if (entity.teleportTo(
                level, pos.x, pos.y, pos.z, EnumSet.of(
                    RelativeMovement.X_ROT, RelativeMovement.Y_ROT,
                    RelativeMovement.X, RelativeMovement.Y, RelativeMovement.Z
                ), yaw, pitch
            )
        ) {
            entity.fallDistance = 0f
            entity.deltaMovement = motion
            entity.hurtMarked = true

            val exitStart = transform.point(from.lerp(now, crossing)).subtract(offset)
            PacketSender.sendToPlayersTrackingEntity(
                entity,
                BPPackets.PORTAL_SNAP_PACKET.of(
                    PortalSnap(
                        entity.id, entity.x, entity.y, entity.z, entity.yRot, entity.xRot, blockPos.asLong(),
                        exitStart, from.distanceTo(now),
                    )
                )
            )
            PortalMobAi.crossed(entity, this, linked)
            PortalApi.fireTeleported(entity, this, linked)
            return true
        }
        return false
    }

    override fun setLevel(level: Level) {
        super.setLevel(level)
        mountTick = Long.MIN_VALUE
        previousMountedPlane = null
        refreshMount(level)
        if (level.isClientSide) {
            ClientPortalRegistry.add(this)
            if (dynamicGeometry) PortalMotions.track(this)
            PortalRenderer.controllerChanged(this)
        } else {
            ServerPortalRegistry.add(this)
            PortalMigration.schedule(this)
            PortalCrossings.invalidate()
        }
    }

    private fun clientGeometryChanged(pairChanged: Boolean = true) {
        if (pairChanged) PortalRenderer.controllerChanged(this)
        ClientPortalRegistry.invalidate()
        PortalLight.refresh(this)
    }

    override fun setRemoved() {
        super.setRemoved()
        (level as? ServerLevel)?.let { SubLevelStraddle.portalRemoved(it, this) }
        if (level?.isClientSide == false) {
            ServerPortalRegistry.remove(this)
            PortalCrossings.invalidate()
        }
        ClientPortalRegistry.remove(this)
        if (level?.isClientSide == true) PortalRenderer.controllerChanged(this)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun setBlockState(blockState: BlockState) {
        val changed = this.blockState !== blockState
        super.setBlockState(blockState)

        if (!changed) return

        geometry = null
        transformCache = null

        if (level?.isClientSide == true) clientGeometryChanged()
    }

    fun markChanged() {
        setChanged()
        level?.sendBlockUpdated(blockPos, blockState, blockState, Block.UPDATE_ALL)
    }

    @Suppress("DEPRECATION")
    fun refreshBox(): Boolean {
        val level = level ?: return false
        if (shape != null) {
            boxReady = true
            return false
        }

        val origin = blockPos
        val seen = HashSet<BlockPos>()
        val queue = ArrayDeque<BlockPos>()
        seen.add(origin)
        queue.add(origin)

        var minX = origin.x
        var minY = origin.y
        var minZ = origin.z
        var maxX = origin.x
        var maxY = origin.y
        var maxZ = origin.z

        while (queue.isNotEmpty() && seen.size < MAX_BLOCKS) {
            val p = queue.removeFirst()
            for (d in Direction.entries) {
                val n = p.relative(d)
                if (abs(n.x - origin.x) > MAX_EXTENT || abs(n.y - origin.y) > MAX_EXTENT || abs(n.z - origin.z) > MAX_EXTENT) continue
                if (n in seen) continue
                if (!level.isLoaded(n)) continue
                if (!level.getBlockState(n).`is`(BPBlocks.PORTAL_EXTENDER)) continue

                seen.add(n)
                queue.add(n)
                minX = min(minX, n.x); minY = min(minY, n.y); minZ = min(minZ, n.z)
                maxX = max(maxX, n.x); maxY = max(maxY, n.y); maxZ = max(maxZ, n.z)
            }
        }

        val newA = BlockPos(maxX - origin.x, maxY - origin.y, maxZ - origin.z)
        val newB = BlockPos(minX - origin.x, minY - origin.y, minZ - origin.z)
        val changed = newA != bb.a || newB != bb.b
        boxReady = true

        if (changed) {
            bb.set(newA, newB)
            markChanged()
            if (!level.isClientSide) PortalCrossings.invalidate()
            if (level.isClientSide) clientGeometryChanged()
        }

        return changed
    }

    override fun saveAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.saveAdditional(tag, registries)
        migration.save(this, tag)
        PortalMask.save(tag, apertureMask)
        if (portalName.isNotEmpty()) tag.putString("portalName", portalName)

        linked?.let {
            // A horizontal shipyard offset can become local Y after reorientation.
            if (BlockPos.of(it.asLong()) == it) tag.putLong("linked", it.asLong())
            else tag.putIntArray("linkedXYZ", intArrayOf(it.x, it.y, it.z))
        }

        if (linkMode != PortalLinkMode.PAIR) tag.putString("linkMode", linkMode.name)
        linkedDim?.let { tag.putString("linkedDim", it.location().toString()) }

        tag.putBoolean("noRender", noRender)
        if (mirror) tag.putBoolean("mirror", true)

        if (exitOnly) tag.putBoolean("exitOnly", true)

        afterEntryWrite?.let { tag.putUUID("afterEntryWrite", it) }
        afterRenderWrite?.let { tag.putUUID("afterRenderWrite", it) }

        if (planeOffset != 0.0) tag.putDouble("planeOffset", planeOffset)

        shape?.let { tag.put("shape", it.save()) }

        if (side != PortalSide.BOTH) tag.putByte("side", side.ordinal.toByte())

        if (gunColor >= 0) tag.putByte("gun", gunColor.toByte())

        if (passThrough) tag.putBoolean("passThrough", true)
        if (orientedCollision) tag.putBoolean("orientedCollision", true)
        thicknessBox?.let { tag.put("thicknessBox", it.save()) }

        if (roll != 0f) tag.putFloat("roll", roll)
        if (obbRotation.pitch != 0f) tag.putFloat("obbPitch", obbRotation.pitch)
        if (obbRotation.yaw != 0f) tag.putFloat("obbYaw", obbRotation.yaw)
        if (rotateAperture) tag.putBoolean("rotateAperture", true)

        if (noSelfRender) tag.putBoolean("noSelfRender", true)
        if (mobVision) tag.putBoolean("mobVision", true)
        if (deepView) tag.putBoolean("deepView", true)
        if (noFog) tag.putBoolean("noFog", true)

        if (shift != Vec3.ZERO) {
            tag.putDouble("shiftRight", shift.x)
            tag.putDouble("shiftUp", shift.y)
            tag.putDouble("shiftFront", shift.z)
        }

        if (sizeOffset != Vec3.ZERO) {
            tag.putDouble("sizeWidth", sizeOffset.x)
            tag.putDouble("sizeHeight", sizeOffset.y)
        }

        if (interpolateGeometry) tag.putBoolean("interpolateGeometry", true)

        if (layers.isNotEmpty()) {
            tag.putDouble("baseRoll", baseRoll)
            tag.putDouble("basePitch", baseTilt.x); tag.putDouble("baseYaw", baseTilt.y)
            baseSize?.let {
                tag.putDouble("baseWidth", it.x)
                tag.putDouble("baseHeight", it.y)
            }
            tag.putDouble("baseR", baseShift.x); tag.putDouble("baseU", baseShift.y); tag.putDouble(
                "baseF",
                baseShift.z
            )
            tag.put("layers", ListTag().apply { layers.forEach { add(it.save()) } })
        }
        if (contributions.isNotEmpty()) {
            tag.put("contrib", ListTag().apply {
                for ([owner, c] in contributions) add(CompoundTag().apply {
                    putLong("owner", owner); putDouble("roll", c.roll)
                    putDouble("pitch", c.tilt.x); putDouble("yaw", c.tilt.y)
                    putDouble("r", c.shift.x); putDouble("u", c.shift.y); putDouble("f", c.shift.z)
                    putDouble("width", c.size.x); putDouble("height", c.size.y)
                    c.pausedLoop?.let { (val tick, val configKey) ->
                        putInt("pausedLoopTick", tick)
                        configKey?.let { key -> putInt("pausedLoopKey", key) }
                    }
                })
            })
        }
    }

    override fun loadAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.loadAdditional(tag, registries)
        apertureMask = PortalMask.load(tag)
        portalName = tag.getString("portalName")

        linkMode = PortalLinkMode.entries.firstOrNull { it.name == tag.getString("linkMode") } ?: PortalLinkMode.PAIR
        linked = tag.getIntArray("linkedXYZ").takeIf { it.size == 3 }?.let { BlockPos(it[0], it[1], it[2]) }
            ?: if (tag.contains("linked", Tag.TAG_LONG.toInt())) BlockPos.of(tag.getLong("linked")) else null
        mirror = tag.getBoolean("mirror")

        linkedDim = if (tag.contains("linkedDim", Tag.TAG_STRING.toInt())) {
            ResourceLocation.tryParse(tag.getString("linkedDim"))?.let { ResourceKey.create(Registries.DIMENSION, it) }
        } else null

        migration.load(this, tag)
        if (tag.contains("noRender")) noRender = tag.getBoolean("noRender")

        exitOnly = tag.getBoolean("exitOnly")
        afterEntryWrite = if (tag.hasUUID("afterEntryWrite")) tag.getUUID("afterEntryWrite") else null
        afterRenderWrite = if (tag.hasUUID("afterRenderWrite")) tag.getUUID("afterRenderWrite") else null

        planeOffset = if (tag.contains("planeOffset")) tag.getDouble("planeOffset") else 0.0

        shape =
            if (tag.contains("shape", Tag.TAG_COMPOUND.toInt())) PortalShape.load(tag.getCompound("shape")) else null

        var boundsChanged = false
        if (tag.contains("posA", Tag.TAG_LONG.toInt()) && tag.contains("posB", Tag.TAG_LONG.toInt())) {
            val a = BlockPos.of(tag.getLong("posA"))
            val b = BlockPos.of(tag.getLong("posB"))
            boundsChanged = a != bb.a || b != bb.b
            bb.set(a, b)
        }

        side = PortalSide.entries.getOrElse(tag.getByte("side").toInt()) { PortalSide.BOTH }

        gunColor = if (tag.contains("gun")) tag.getByte("gun").toInt() else -1

        passThrough = tag.getBoolean("passThrough")
        orientedCollision = tag.getBoolean("orientedCollision")
        thicknessBox = if (tag.contains("thicknessBox", Tag.TAG_COMPOUND.toInt()))
            PortalThicknessBox.load(tag.getCompound("thicknessBox")) else null

        obbRotation = PortalRotation(tag.getFloat("obbPitch"), tag.getFloat("obbYaw"), tag.getFloat("roll"))
        rotateAperture = tag.getBoolean("rotateAperture")

        noSelfRender = tag.getBoolean("noSelfRender")
        mobVision = tag.getBoolean("mobVision")
        deepView = tag.getBoolean("deepView")
        noFog = tag.getBoolean("noFog")

        shift = Vec3(tag.getDouble("shiftRight"), tag.getDouble("shiftUp"), tag.getDouble("shiftFront"))

        val wasAnimating = animating
        val hadLoop = layers.any { it.loop != null }
        layers.clear()
        if (tag.contains("layers", Tag.TAG_LIST.toInt())) {
            for (t in tag.getList("layers", Tag.TAG_COMPOUND.toInt())) layers += PortalMotion.load(t as CompoundTag)
        }
        if (hadLoop || layers.any { it.loop != null }) motionDiscontinuity++
        baseRoll = if (tag.contains("baseRoll")) tag.getDouble("baseRoll") else roll.toDouble()
        baseTilt = if (tag.contains("basePitch")) Vec3(tag.getDouble("basePitch"), tag.getDouble("baseYaw"), 0.0)
        else Vec3(obbRotation.pitch.toDouble(), obbRotation.yaw.toDouble(), 0.0)

        baseShift = if (tag.contains("baseR")) Vec3(
            tag.getDouble("baseR"),
            tag.getDouble("baseU"),
            tag.getDouble("baseF")
        ) else shift

        sizeOffset = Vec3(tag.getDouble("sizeWidth"), tag.getDouble("sizeHeight"), 0.0)
        baseSize = if (layers.any { it.resizes } && tag.contains("baseWidth"))
            Vec3(tag.getDouble("baseWidth"), tag.getDouble("baseHeight"), 0.0) else null

        interpolateGeometry = tag.getBoolean("interpolateGeometry")

        contributions.clear()
        if (tag.contains("contrib", Tag.TAG_LIST.toInt())) {
            for (t in tag.getList("contrib", Tag.TAG_COMPOUND.toInt())) {
                val c = t as CompoundTag
                contributions[c.getLong("owner")] = PortalMotions.Contribution(
                    c.getDouble("roll"), Vec3(c.getDouble("r"), c.getDouble("u"), c.getDouble("f")),
                    if (c.contains("pausedLoopTick")) PortalMotions.PausedLoop(
                        c.getInt("pausedLoopTick"),
                        if (c.contains("pausedLoopKey")) c.getInt("pausedLoopKey") else null
                    ) else null,
                    Vec3(c.getDouble("width"), c.getDouble("height"), 0.0),
                    Vec3(c.getDouble("pitch"), c.getDouble("yaw"), 0.0),
                )
            }
        }

        if (level?.isClientSide == true) {
            if (dynamicGeometry) PortalMotions.track(this)
            clientGeometryChanged(pairChanged = boundsChanged || wasAnimating != animating)
        }
    }

    override fun getUpdateTag(registries: HolderLookup.Provider): CompoundTag {
        return super.getUpdateTag(registries).also {
            saveAdditional(it, registries)
            it.putLong("posA", bb.a.asLong())
            it.putLong("posB", bb.b.asLong())
        }
    }

    override fun getUpdatePacket(): ClientboundBlockEntityDataPacket = ClientboundBlockEntityDataPacket.create(this)

    companion object {
        const val MAX_EXTENT = 32
        const val MAX_BLOCKS = 16384
        const val MAX_NAME_LENGTH = 64
        const val MAX_PLANE_OFFSET = 2.0
        const val MAX_SHIFT = 64.0

        @JvmStatic
        fun clampShift(v: Vec3): Vec3 {
            fun c(d: Double) = if (d.isFinite()) d.coerceIn(-MAX_SHIFT, MAX_SHIFT) else 0.0
            return Vec3(c(v.x), c(v.y), c(v.z))
        }

        const val BOX_REFRESH_TICKS = 200L
        const val SEARCH_MARGIN = 4.0
        const val MAX_BOX_SEARCH_SIZE = 256.0

        @JvmStatic
        fun markBoxesDirty(level: ServerLevel, pos: BlockPos) {
            for (be in ServerPortalRegistry.of(level)) {
                if (be.shape != null) continue
                val o = be.blockPos
                if (abs(o.x - pos.x) <= MAX_EXTENT + 1 && abs(o.y - pos.y) <= MAX_EXTENT + 1 && abs(o.z - pos.z) <= MAX_EXTENT + 1) {
                    be.boxReady = false
                }
            }
        }
    }
}
