package dev.dominiklol.brokenportals.api.surface

import dev.dominiklol.brokenportals.api.*
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlock
import dev.dominiklol.brokenportals.impl.block.PortalMask
import net.minecraft.resources.ResourceLocation
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.compat.sable.SablePortalMount
import dev.dominiklol.brokenportals.impl.far.FarChunkSender
import dev.dominiklol.brokenportals.impl.handling.PortalCrossings
import dev.dominiklol.brokenportals.impl.network.PortalPlayerSnapPacket
import dev.dominiklol.brokenportals.impl.phys.PortalFling
import dev.dominiklol.brokenportals.impl.registry.BPBlocks
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.dominiklol.brokenportals.impl.server.PortalExitSpot
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.GlobalPos
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.RelativeMovement
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.portal.DimensionTransition
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.event.game.ServerEvents
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Predicate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

@ForceRuntimeInit
@Suppress("unused", "MemberVisibilityCanBePrivate", "TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
object PortalApi {
    private const val MAX_LINK_OFFSET_XZ = 33_554_431
    private const val MAX_LINK_OFFSET_Y = 2047

    init {
        ServerEvents.START.on { reapplyKeepLoaded(server) }
    }

    @JvmStatic
    fun name(portal: PortalControllerBlockEntity): String = portal.portalName

    /** Exact, case-sensitive match in loaded chunks. Names need not be unique. */
    @JvmStatic
    fun findNamed(level: ServerLevel, name: String): List<PortalControllerBlockEntity> {
        requireServerThread(level)
        val wanted = name.trim()
        if (wanted.isEmpty()) return emptyList()
        return loaded(level).filter { it.portalName == wanted }
    }

    /** Uses the editor's normalization and length limit. An empty name clears the label. */
    @JvmStatic
    fun setName(portal: PortalControllerBlockEntity, name: String): PortalResult<Unit> {
        if (!editable(portal)) return err(PortalFailure.NOT_LOADED)
        val before = portal.portalName
        portal.portalName = name
        if (before != portal.portalName) portal.markChanged()
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun setMask(portal: PortalControllerBlockEntity, mask: ResourceLocation?): PortalResult<Unit> {
        if (!editable(portal)) return err(PortalFailure.NOT_LOADED)
        if (mask != null && (portal.isInfinite || !mask.path.endsWith(".png"))) return err(PortalFailure.INCOMPATIBLE)
        portal.apertureMask = mask?.let(PortalMask::Image)
        portal.markChanged()
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun plane(portal: PortalControllerBlockEntity): PortalPlane = portal.portalPlane

    @JvmStatic
    fun orientation(portal: PortalControllerBlockEntity): PortalOrientation = portal.orientation

    @JvmStatic
    fun shape(portal: PortalControllerBlockEntity): PortalShape? = portal.shape

    @JvmStatic
    fun shift(portal: PortalControllerBlockEntity): Vec3 = portal.shift

    @JvmStatic
    fun planeOffset(portal: PortalControllerBlockEntity): Double = portal.planeOffset

    @JvmStatic
    fun isAnimating(portal: PortalControllerBlockEntity): Boolean = portal.animating

    @JvmStatic
    fun isPassThrough(portal: PortalControllerBlockEntity): Boolean = portal.passThrough

    @JvmStatic
    fun hasOrientedCollision(portal: PortalControllerBlockEntity): Boolean = portal.orientedCollision

    /** Reads the visibility setting independently of exit-only mode. */
    @JvmStatic
    fun isVisible(portal: PortalControllerBlockEntity): Boolean = !portal.noRender

    @JvmStatic
    fun isExitOnly(portal: PortalControllerBlockEntity): Boolean = portal.exitOnly

    @JvmStatic
    fun isMirror(portal: PortalControllerBlockEntity): Boolean = portal.mirror

    @JvmStatic
    fun canMirror(portal: PortalControllerBlockEntity): Boolean = portal.canMirror

    @JvmStatic
    fun hasMobVision(portal: PortalControllerBlockEntity): Boolean = portal.mobVision

    @JvmStatic
    fun setMobVision(portal: PortalControllerBlockEntity, enabled: Boolean): PortalResult<Unit> {
        if (!editable(portal)) return err(PortalFailure.NOT_LOADED)
        if (portal.mobVision != enabled) {
            portal.mobVision = enabled
            portal.markChanged()
        }
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun setMirror(portal: PortalControllerBlockEntity, enabled: Boolean): PortalResult<Unit> {
        if (!editable(portal)) return err(PortalFailure.NOT_LOADED)
        if (enabled && !portal.canMirror) return err(PortalFailure.INCOMPATIBLE)
        if (portal.mirror != enabled || (enabled && portal.exitOnly)) {
            portal.mirror = enabled
            if (enabled) portal.exitOnly = false
            entryChanged(portal)
        }
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun setExitOnly(portal: PortalControllerBlockEntity, exitOnly: Boolean): PortalResult<Unit> {
        if (!editable(portal)) return err(PortalFailure.NOT_LOADED)
        if (exitOnly && portal.mirror) return err(PortalFailure.INCOMPATIBLE)
        if (portal.exitOnly != exitOnly) {
            portal.exitOnly = exitOnly
            entryChanged(portal)
        }
        return PortalResult.Ok(Unit)
    }

    /** A loaded pair is enabled when at least one endpoint accepts entry. */
    @JvmStatic
    fun isPairEnabled(portal: PortalControllerBlockEntity): Boolean {
        if (portal.linkMode != PortalLinkMode.PAIR) return false
        val other = portal.partner() ?: return false
        return !portal.exitOnly || !other.exitOnly
    }

    /** Matches the Enable Pair and Disable Pair after-actions. Enabling opens both ends. */
    @JvmStatic
    fun setPairEnabled(portal: PortalControllerBlockEntity, enabled: Boolean): PortalResult<Unit> {
        if (!editable(portal)) return err(PortalFailure.NOT_LOADED)
        if (portal.linkMode != PortalLinkMode.PAIR) return err(PortalFailure.INCOMPATIBLE)
        if (portal.linkedPos == null) return err(PortalFailure.NOT_LINKED)
        val other = portal.partner() ?: return err(PortalFailure.NOT_LOADED)
        if (!editable(other)) return err(PortalFailure.NOT_LOADED)
        val exitOnly = !enabled
        if (portal.exitOnly != exitOnly || other.exitOnly != exitOnly) {
            portal.exitOnly = exitOnly
            other.exitOnly = exitOnly
            entryChanged(portal, other)
        }
        return PortalResult.Ok(Unit)
    }

    private fun editable(portal: PortalControllerBlockEntity): Boolean {
        val level = portal.level as? ServerLevel ?: return false
        requireServerThread(level)
        return !portal.isRemoved && level.isLoaded(portal.blockPos) && level.getBlockEntity(portal.blockPos) === portal
    }

    private fun entryChanged(vararg portals: PortalControllerBlockEntity) {
        PortalCrossings.invalidate()
        for (portal in portals) portal.markChanged()
        refreshViewers(*portals)
    }

    @JvmStatic
    fun isMaster(portal: PortalControllerBlockEntity): Boolean = portal.linkMode == PortalLinkMode.MASTER

    @JvmStatic
    fun isEntrance(portal: PortalControllerBlockEntity): Boolean = portal.linkMode == PortalLinkMode.ENTRANCE

    /** Returns the configured address even if the destination chunk is unloaded. */
    @JvmStatic
    fun destination(portal: PortalControllerBlockEntity): GlobalPos? = PortalRoutes.configured(portal)

    /** Resolves the player's remembered entrance, falling back to the configured destination. */
    @JvmStatic
    fun destination(portal: PortalControllerBlockEntity, player: ServerPlayer): GlobalPos? {
        val server = serverOf(portal) ?: return null
        if (player.serverLevel().server !== server) return null
        return PortalRoutes.destination(server, portal, player)
    }

    @JvmStatic
    fun partner(portal: PortalControllerBlockEntity, player: ServerPlayer): PortalControllerBlockEntity? {
        val server = serverOf(portal) ?: return null
        if (player.serverLevel().server !== server) return null
        return PortalRoutes.partner(server, portal, player)
    }

    @JvmStatic
    fun transform(portal: PortalControllerBlockEntity, player: ServerPlayer): PortalTransform? =
        partner(portal, player)?.let { portal.transformTo(it) }

    /** Converts an unlinked controller into an N:1 master. Repeated calls keep its default. */
    @JvmStatic
    fun makeMaster(portal: PortalControllerBlockEntity): PortalResult<Unit> {
        if (!editable(portal)) return err(PortalFailure.NOT_LOADED)
        if (isMaster(portal)) return PortalResult.Ok(Unit)
        if (portal.linkedPos != null || isEntrance(portal)) return err(PortalFailure.INCOMPATIBLE)
        return configureRoute(portal, PortalLinkMode.MASTER, null)
    }

    @JvmStatic
    fun addEntrance(master: PortalControllerBlockEntity, entrance: PortalControllerBlockEntity): PortalResult<Unit> {
        if (!editable(master) || !editable(entrance)) return err(PortalFailure.NOT_LOADED)
        if (!isMaster(master) || isMaster(entrance)) return err(PortalFailure.INCOMPATIBLE)
        if (entrance.linkedPos != null) {
            if (isEntrance(entrance) && entrance.partner() === master) return PortalResult.Ok(Unit)
            return err(PortalFailure.INCOMPATIBLE)
        }
        return configureRoute(entrance, PortalLinkMode.ENTRANCE, master)
    }

    /** Pass null to clear the fallback. Personal return routes still take precedence. */
    @JvmStatic
    fun setDefaultEntrance(
        master: PortalControllerBlockEntity, entrance: PortalControllerBlockEntity?,
    ): PortalResult<Unit> {
        if (!editable(master) || (entrance != null && !editable(entrance))) return err(PortalFailure.NOT_LOADED)
        if (!isMaster(master)) return err(PortalFailure.INCOMPATIBLE)
        return configureRoute(master, PortalLinkMode.MASTER, entrance)
    }

    /** Detaches one entrance and clears its master's default if it pointed here. */
    @JvmStatic
    fun removeEntrance(entrance: PortalControllerBlockEntity): PortalResult<Unit> {
        if (!editable(entrance)) return err(PortalFailure.NOT_LOADED)
        if (!isEntrance(entrance)) return err(PortalFailure.INCOMPATIBLE)
        val master = entrance.partner()
        if (master == null && entrance.linkedPos != null) {
            val address = destination(entrance) ?: return err(PortalFailure.NOT_LINKED)
            val level = serverOf(entrance)?.getLevel(address.dimension())
            if (level == null || !level.isLoaded(address.pos())) return err(PortalFailure.NOT_LOADED)
        }
        if (master != null && destination(master) == PortalRoutes.address(entrance)) {
            val cleared = setDefaultEntrance(master, null)
            if (cleared is PortalResult.Err) return cleared
        }
        return configureRoute(entrance, PortalLinkMode.PAIR, null)
    }

    /** Detach entrances first. Unloaded entrances keep their configured address until detached. */
    @JvmStatic
    fun clearMaster(master: PortalControllerBlockEntity): PortalResult<Unit> {
        if (!editable(master)) return err(PortalFailure.NOT_LOADED)
        if (!isMaster(master) || master.linkedPos != null) return err(PortalFailure.INCOMPATIBLE)
        val server = serverOf(master) ?: return err(PortalFailure.NOT_LOADED)
        val address = PortalRoutes.address(master)
        if (server.allLevels.any { level -> loaded(level).any { isEntrance(it) && destination(it) == address } }) {
            return err(PortalFailure.INCOMPATIBLE)
        }
        return configureRoute(master, PortalLinkMode.PAIR, null)
    }

    private fun configureRoute(
        portal: PortalControllerBlockEntity, mode: PortalLinkMode, target: PortalControllerBlockEntity?,
    ): PortalResult<Unit> {
        if (portal.mirror || (target != null && portal.level?.server !== target.level?.server)) {
            return err(PortalFailure.INCOMPATIBLE)
        }
        if (target != null) checkCompatible(portal, target)?.let { return err(it) }
        if (PortalRoutes.configure(portal, mode, target) != null) return err(PortalFailure.INCOMPATIBLE)
        PortalCrossings.invalidate()
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun isPortalInfinite(level: BlockGetter, pos: BlockPos): Boolean {
        val be = level.getBlockEntity(pos) as? PortalControllerBlockEntity ?: return false
        return isPortalInfinite(be)
    }

    @JvmStatic
    fun isPortalInfinite(controller: PortalControllerBlockEntity): Boolean = controller.isInfinite

    @JvmStatic
    fun partner(portal: PortalControllerBlockEntity): PortalControllerBlockEntity? = portal.partner()

    @JvmStatic
    fun isLinked(portal: PortalControllerBlockEntity): Boolean = portal.partner() != null

    /**
     * Getter for Portal Side the entity can teleport through
     */
    @JvmStatic
    fun side(portal: PortalControllerBlockEntity): PortalSide = portal.side

    /**
     * Getter for Portal Roll degrees in view
     */
    @JvmStatic
    fun roll(portal: PortalControllerBlockEntity): Float = Mth.wrapDegrees(portal.roll)

    @JvmStatic
    fun isOneWay(portal: PortalControllerBlockEntity): Boolean = portal.exitOnly || portal.partner()?.exitOnly == true

    @JvmStatic
    @JvmOverloads
    fun find(
        server: MinecraftServer, dim: ResourceKey<Level>, pos: BlockPos, load: Boolean = false
    ): PortalControllerBlockEntity? {
        val level = server.getLevel(dim) ?: return null
        if (!load && !level.isLoaded(pos)) return null
        if (load) level.getChunkAt(pos)
        return level.getBlockEntity(pos) as? PortalControllerBlockEntity
    }

    @JvmStatic
    fun loaded(level: ServerLevel): List<PortalControllerBlockEntity> =
        ServerPortalRegistry.of(level).filter { !it.isRemoved }

    private fun keyOf(portal: PortalControllerBlockEntity): PortalIndex.Key? {
        val level = portal.level ?: return null
        return PortalIndex.Key(level.dimension(), portal.blockPos)
    }

    @JvmStatic
    fun tag(portal: PortalControllerBlockEntity, tag: String): Boolean {
        val server = serverOf(portal) ?: return false
        return PortalIndex.of(server).addTag(keyOf(portal) ?: return false, tag)
    }

    @JvmStatic
    fun untag(portal: PortalControllerBlockEntity, tag: String): Boolean {
        val server = serverOf(portal) ?: return false
        return PortalIndex.of(server).removeTag(keyOf(portal) ?: return false, tag)
    }

    @JvmStatic
    fun tags(portal: PortalControllerBlockEntity): Set<String> {
        val server = portal.level?.server ?: return emptySet()
        return PortalIndex.of(server).tagsOf(keyOf(portal) ?: return emptySet())
    }

    @JvmStatic
    @JvmOverloads
    fun findTagged(server: MinecraftServer, tag: String, load: Boolean = false): List<PortalControllerBlockEntity> {
        val index = PortalIndex.of(server)
        val out = ArrayList<PortalControllerBlockEntity>()

        for (key in index.tagged(tag)) {
            val level = server.getLevel(key.dim) ?: continue
            if (!load && !level.isLoaded(key.pos)) continue
            val be = find(server, key.dim, key.pos, load)

            if (be == null || be.isRemoved) {
                index.removeTag(key, tag)
                continue
            }

            out += be
        }

        return out
    }

    @JvmStatic
    @JvmOverloads
    fun findTaggedOne(server: MinecraftServer, tag: String, load: Boolean = false): PortalControllerBlockEntity? =
        findTagged(server, tag, load).firstOrNull()

    /**
     * Builds an infinite horizontal placement with its plane at absolute [planeY].
     * [pos] anchors the controller. [facing] determines which side is FRONT.
     * [offsetRight] and [offsetUp] are local offsets with north as the portal top.
     * Call [create] or [createPair] to place the controller in the world.
     */
    @JvmStatic
    @JvmOverloads
    fun infiniteHorizontal(
        level: ServerLevel,
        pos: BlockPos,
        planeY: Double,
        facing: Direction = Direction.UP,
        side: PortalSide = PortalSide.BOTH,
        offsetRight: Double = 0.0,
        offsetUp: Double = 0.0,
        replace: Boolean = false,
    ): PortalPlacement {
        require(facing.axis == Direction.Axis.Y) { "Horizontal portals must face UP or DOWN" }
        return infinitePlacement(level, pos, planeY, facing, side, offsetRight, offsetUp, replace)
    }

    /** Absolute X for east/west faces or absolute Z for north/south faces. */
    @JvmStatic
    @JvmOverloads
    fun infiniteVertical(
        level: ServerLevel,
        pos: BlockPos,
        planeCoordinate: Double,
        facing: Direction,
        side: PortalSide = PortalSide.BOTH,
        offsetRight: Double = 0.0,
        offsetUp: Double = 0.0,
        replace: Boolean = false,
    ): PortalPlacement {
        require(facing.axis.isHorizontal) { "Vertical portals must face a horizontal direction" }
        return infinitePlacement(level, pos, planeCoordinate, facing, side, offsetRight, offsetUp, replace)
    }

    private fun infinitePlacement(
        level: ServerLevel, pos: BlockPos, coordinate: Double, facing: Direction,
        side: PortalSide, offsetRight: Double, offsetUp: Double, replace: Boolean,
    ): PortalPlacement {
        require(coordinate.isFinite() && offsetRight.isFinite() && offsetUp.isFinite()) {
            "Portal plane and offsets must be finite"
        }
        val origin = Vec3.atCenterOf(pos).get(facing.axis)
        val offsetFront = (coordinate - origin) * facing.axisDirection.step
        return PortalPlacement(
            level = level,
            pos = pos,
            front = facing,
            shape = PortalShape.infinite(offsetFront).copy(offsetRight = offsetRight, offsetUp = offsetUp),
            side = side,
            replace = replace,
        )
    }

    @JvmStatic
    fun create(placement: PortalPlacement): PortalResult<PortalControllerBlockEntity> {
        val level = placement.level
        val pos = placement.pos
        requireServerThread(level)
        if (!placement.validMask) return err(PortalFailure.INCOMPATIBLE)
        if (!placement.orientation.isValid) return err(PortalFailure.INVALID_ORIENTATION)
        if (!level.isInWorldBounds(pos) || !SablePortalMount.canHold(level, pos)) return err(PortalFailure.PLACE_FAILED)

        level.getChunkAt(pos)

        val controller = BPBlocks.PORTAL_CONTROLLER.get()
        val existing = level.getBlockState(pos)
        if (!placement.replace && !existing.isAir && !existing.canBeReplaced() && !existing.`is`(controller)) {
            return err(PortalFailure.OCCUPIED)
        }

        val state = controller.defaultBlockState().setValue(PortalControllerBlock.FRONT, placement.front)
            .setValue(PortalControllerBlock.TOP, placement.top)
            .setValue(PortalControllerBlock.MIRRORED, placement.mirrored)

        if (!level.setBlock(pos, state, Block.UPDATE_ALL) && level.getBlockState(pos) != state) {
            return err(PortalFailure.PLACE_FAILED)
        }

        val be = level.getBlockEntity(pos) as? PortalControllerBlockEntity ?: return err(PortalFailure.PLACE_FAILED)
        be.apertureMask = placement.mask?.let(PortalMask::Image)
        be.shape = placement.shape
        be.side = placement.side
        be.roll = placement.roll
        be.refreshBox()
        be.markChanged()
        for (l in createdListeners) l.onPortal(be)
        return PortalResult.Ok(be)
    }

    @JvmStatic
    @JvmOverloads
    fun createPair(
        a: PortalPlacement, b: PortalPlacement, oneWay: Boolean = false
    ): PortalResult<Pair<PortalControllerBlockEntity, PortalControllerBlockEntity>> {
        if (a.level === b.level && a.pos == b.pos) return err(PortalFailure.SAME_PORTAL)
        if (!a.orientation.isValid || !b.orientation.isValid) return err(PortalFailure.INVALID_ORIENTATION)
        if (!a.validMask || !b.validMask) return err(PortalFailure.INCOMPATIBLE)
        if (a.mirrored != b.mirrored) return err(PortalFailure.MIRROR_MISMATCH)
        if (a.shape != null && b.shape != null && !a.shape.sameSizeAs(b.shape)) return err(PortalFailure.SIZE_MISMATCH)

        val first = when (val r = create(a)) {
            is PortalResult.Ok -> r.value
            is PortalResult.Err -> return r
        }
        val second = when (val r = create(b)) {
            is PortalResult.Ok -> r.value
            is PortalResult.Err -> {
                remove(first); return r
            }
        }
        when (val r = link(first, second, oneWay)) {
            is PortalResult.Err -> {
                remove(first); remove(second); return r
            }

            is PortalResult.Ok -> {}
        }
        return PortalResult.Ok(first to second)
    }

    @JvmStatic
    fun createOneWay(
        entry: PortalPlacement, exit: PortalPlacement
    ): PortalResult<Pair<PortalControllerBlockEntity, PortalControllerBlockEntity>> =
        createPair(entry, exit, oneWay = true)

    @JvmStatic
    fun remove(portal: PortalControllerBlockEntity) {
        val level = portal.level as? ServerLevel ?: return
        requireServerThread(level)
        for (l in removedListeners) l.onPortal(portal)
        unlink(portal)
        setKeepLoaded(portal, false)
        keyOf(portal)?.let { PortalIndex.of(level.server).forget(it) }
        level.removeBlock(portal.blockPos, false)
    }

    @JvmStatic
    fun checkCompatible(a: PortalControllerBlockEntity, b: PortalControllerBlockEntity): PortalFailure? {
        val oa = a.orientation
        val ob = b.orientation
        if (!oa.isValid || !ob.isValid) return PortalFailure.INVALID_ORIENTATION
        if (oa.mirrored != ob.mirrored) return PortalFailure.MIRROR_MISMATCH
        if (!a.boxReady) a.refreshBox()
        if (!b.boxReady) b.refreshBox()
        if (!a.nominalAperturesMatch(b)) {
            return PortalFailure.SIZE_MISMATCH
        }
        if (a.transformTo(b) == null || b.transformTo(a) == null) return PortalFailure.INCOMPATIBLE
        return null
    }

    @JvmStatic
    @JvmOverloads
    fun link(
        a: PortalControllerBlockEntity, b: PortalControllerBlockEntity, oneWay: Boolean = false
    ): PortalResult<Unit> {
        val la = a.level as? ServerLevel ?: return err(PortalFailure.NOT_LOADED)
        val lb = b.level as? ServerLevel ?: return err(PortalFailure.NOT_LOADED)
        requireServerThread(la)
        if (a.linkMode != PortalLinkMode.PAIR || b.linkMode != PortalLinkMode.PAIR) return err(PortalFailure.INCOMPATIBLE)
        if (a === b || (la === lb && a.blockPos == b.blockPos)) return err(PortalFailure.SAME_PORTAL)
        if (a.isRemoved || b.isRemoved) return err(PortalFailure.NOT_A_PORTAL)

        val d = b.blockPos.subtract(a.blockPos)
        if (!a.mounted && !b.mounted &&
            (!validLinkOffset(a.orientation, d) || !validLinkOffset(b.orientation, a.blockPos.subtract(b.blockPos)))) {
            return err(PortalFailure.OUT_OF_RANGE)
        }

        checkCompatible(a, b)?.let { return err(it) }

        val oldPartners = listOfNotNull(a.partner(), b.partner())
        (val first, val second) = a.linked to a.linkedDim
        (val first1 = first, val second1 = second) = b.linked to b.linkedDim
        val savedExitA = a.exitOnly
        val savedExitB = b.exitOnly
        val savedMirrorA = a.mirror
        val savedMirrorB = b.mirror

        aim(a, b)
        aim(b, a)

        a.exitOnly = false
        b.exitOnly = oneWay

        if (a.partner() !== b || b.partner() !== a) {
            a.linked = first; a.linkedDim = second
            b.linked = first1; b.linkedDim = second1
            a.exitOnly = savedExitA; b.exitOnly = savedExitB
            a.mirror = savedMirrorA; b.mirror = savedMirrorB
            return err(PortalFailure.INCOMPATIBLE)
        }

        val dropped = oldPartners.filter { it !== a && it !== b }
        for (old in dropped) clear(old)
        a.markChanged()
        b.markChanged()
        refreshViewers(a, b, *dropped.toTypedArray())
        for (l in linkListeners) l.onLinked(a, b)
        for (old in dropped) for (l in unlinkListeners) l.onPortal(old)
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun linkFacing(a: PortalControllerBlockEntity, b: PortalControllerBlockEntity): PortalResult<Unit> {
        val level = a.level as? ServerLevel ?: return err(PortalFailure.NOT_LOADED)
        if (b.level !is ServerLevel) return err(PortalFailure.NOT_LOADED)
        requireServerThread(level)
        if (a.isRemoved || b.isRemoved) return err(PortalFailure.NOT_A_PORTAL)
        if (a.linkMode != PortalLinkMode.PAIR || b.linkMode != PortalLinkMode.PAIR) return err(PortalFailure.INCOMPATIBLE)
        if (a === b || a.linkedPos != null || b.linkedPos != null || a.isGunPortal || b.isGunPortal ||
            !a.passThrough || !b.passThrough || a.side == PortalSide.BOTH || a.side != b.side ||
            a.shape == null || b.shape == null || a.isInfinite || b.isInfinite || b.roll != 0f || b.animating ||
            b.contributions.isNotEmpty()) return link(a, b)

        checkCompatible(a, b)?.let { return err(it) }
        val orientation = b.orientation
        val state = b.blockState
        val shape = b.shape ?: return err(PortalFailure.INCOMPATIBLE)
        val side = b.side
        val result = setOrientation(b, orientation.copy(front = orientation.front.opposite))
        if (result is PortalResult.Err) return result
        setSide(b, if (side == PortalSide.FRONT) PortalSide.BACK else PortalSide.FRONT)
        val linked = link(a, b)
        if (linked is PortalResult.Err) {
            b.reorient(state)
            b.shape = shape
            b.side = side
            b.refreshBox()
            b.markChanged()
            refreshViewers(b)
        }
        return linked
    }

    @JvmStatic
    @JvmOverloads
    fun link(
        a: PortalControllerBlockEntity, dim: ResourceKey<Level>, pos: BlockPos, oneWay: Boolean = false
    ): PortalResult<Unit> {
        val server = a.level?.server ?: return err(PortalFailure.NOT_LOADED)
        if (server.getLevel(dim) == null) return err(PortalFailure.NOT_LOADED)
        val b = find(server, dim, pos, load = true) ?: return err(PortalFailure.NOT_A_PORTAL)
        return link(a, b, oneWay)
    }

    @JvmStatic
    fun unlink(portal: PortalControllerBlockEntity) {
        val level = portal.level ?: return
        requireServerThread(level)
        val partner = portal.partner().takeIf { portal.linkMode == PortalLinkMode.PAIR }
        if (portal.linked == null && partner == null) return
        clear(portal)
        partner?.let(::clear)
        refreshViewers(*listOfNotNull(portal, partner).toTypedArray())
        for (l in unlinkListeners) l.onPortal(portal)
        partner?.let { p -> for (l in unlinkListeners) l.onPortal(p) }
    }

    @JvmStatic
    fun setOneWay(entry: PortalControllerBlockEntity, exit: PortalControllerBlockEntity): PortalResult<Unit> {
        if (entry.partner() !== exit || exit.partner() !== entry) return err(PortalFailure.NOT_LINKED)
        entry.level?.let(::requireServerThread)
        if (!entry.exitOnly && exit.exitOnly) return PortalResult.Ok(Unit)
        entry.exitOnly = false
        exit.exitOnly = true
        entry.markChanged()
        exit.markChanged()
        refreshViewers(entry, exit)
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun setTwoWay(portal: PortalControllerBlockEntity) {
        portal.level?.let(::requireServerThread)
        val pair = listOfNotNull(portal, portal.partner())
        var changed = false
        for (p in pair) if (p.exitOnly) {
            p.exitOnly = false; p.markChanged(); changed = true
        }
        if (changed) refreshViewers(*pair.toTypedArray())
    }

    @JvmStatic
    fun copy(
        source: PortalControllerBlockEntity, level: ServerLevel, pos: BlockPos, orientation: PortalOrientation,
    ): PortalResult<PortalControllerBlockEntity> {
        requireServerThread(level)
        if (source.isRemoved || source.isGunPortal) return err(PortalFailure.NOT_A_PORTAL)
        if (!orientation.isValid) return err(PortalFailure.INVALID_ORIENTATION)
        if (!level.isLoaded(pos) || !level.getBlockState(pos).isAir) return err(PortalFailure.OCCUPIED)
        val shape = fixedShape(source) ?: return err(PortalFailure.INCOMPATIBLE)

        val copy = shape.copy(
            offsetRight = if (shape.infinite) 0.0 else (shape.width - 1.0) / 2.0 - floor((shape.width - 1.0) / 2.0),
            offsetUp = if (shape.infinite) 0.0 else (shape.height - 1.0) / 2.0,
            offsetFront = 0.0,
        )

        val o = orientation.copy(mirrored = source.orientation.mirrored)
        val depth = backingDepth(level, pos, o, copy)
        val backed = depth > 0

        val placement = PortalPlacement(
            level, pos, o.front, o.top, o.mirrored,
            if (backed) copy.copy(offsetFront = -0.5, thickness = depth.toDouble()) else copy,
            if (backed) PortalSide.FRONT else source.side,
            source.roll,
        )

        val result = create(placement)

        if (result is PortalResult.Ok) {
            val portal = result.value
            setPassThrough(portal, backed || source.passThrough)
            setThicknessBox(portal, source.thicknessBox)
            setOrientedCollision(portal, source.orientedCollision)
            portal.obbRotation = source.obbRotation
            portal.rotateAperture = source.rotateAperture
            portal.markChanged()
            setVisible(portal, !source.noRender)
            setRenderingOptions(portal, source.noSelfRender, source.interpolateGeometry)
            setDeepRecursion(portal, source.deepView)
            setRecursionFog(portal, !source.noFog)
            if (!backed) setPlaneOffset(portal, source.planeOffset)
            if (source.mirror) {
                portal.mirror = source.mirror
                portal.markChanged()
            }
        }

        return result
    }

    @JvmStatic
    fun hasBacking(level: Level, pos: BlockPos, orientation: PortalOrientation, shape: PortalShape): Boolean =
        backingDepth(level, pos, orientation, shape) > 0

    @JvmStatic
    fun backingDepth(level: Level, pos: BlockPos, orientation: PortalOrientation, shape: PortalShape): Int {
        if (!orientation.isValid || shape.infinite || shape.width > 512.0 || shape.height > 512.0) return 0

        val box = shape.localBox(orientation).move(pos)
        val right = Vec3.atLowerCornerOf(orientation.right)
        val up = Vec3.atLowerCornerOf(orientation.top.normal)
        val normal = Vec3.atLowerCornerOf(orientation.front.normal)
        val width = ceil(shape.width).toInt()
        val height = ceil(shape.height).toInt()
        val start = box.center.subtract(normal)
        var depth = 1

        for (u in 0 until height) for (r in 0 until width) {
            val p = BlockPos.containing(start
                .add(right.scale((r + 0.5) * shape.width / width - shape.width / 2.0))
                .add(up.scale((u + 0.5) * shape.height / height - shape.height / 2.0)))
            if (!level.isInWorldBounds(p) || !level.isLoaded(p)) return 0
            if (!level.getBlockState(p).isFaceSturdy(level, p, orientation.front)) return 0
            if (depth == 6) continue
            var columnDepth = 1
            for (i in 1 until 6) {
                val behind = p.relative(orientation.front.opposite, i)
                if (!level.isInWorldBounds(behind) || !level.isLoaded(behind)) break
                if (level.getBlockState(behind).getCollisionShape(level, behind).isEmpty) break
                columnDepth++
            }
            depth = maxOf(depth, columnDepth)

        }
        return depth
    }

    @JvmStatic
    fun resize(portal: PortalControllerBlockEntity, width: Double, height: Double): PortalResult<Unit> {
        val level = portal.level as? ServerLevel ?: return err(PortalFailure.NOT_LOADED)
        requireServerThread(level)

        if (!width.isFinite() || !height.isFinite() || width <= 0.0 || height <= 0.0) return err(PortalFailure.INCOMPATIBLE)
        val a = fixedShape(portal) ?: return err(PortalFailure.INCOMPATIBLE)
        if (a.infinite) return err(PortalFailure.INCOMPATIBLE)
        val partner = portal.partner().takeIf { portal.linkMode == PortalLinkMode.PAIR }
        if (portal.linkedPos != null && partner == null && portal.linkMode == PortalLinkMode.PAIR) return err(PortalFailure.NOT_LOADED)
        if (partner == null) return setShape(portal, a.copy(width = width, height = height))
        val b = fixedShape(partner) ?: return err(PortalFailure.INCOMPATIBLE)
        if (b.infinite) return err(PortalFailure.INCOMPATIBLE)
        val oldA = portal.shape
        val oldB = partner.shape

        portal.shape = a.copy(width = width, height = height)
        partner.shape = b.copy(width = width, height = height)
        portal.refreshBox()
        partner.refreshBox()

        checkCompatible(portal, partner)?.let {
            portal.shape = oldA
            partner.shape = oldB
            portal.refreshBox()
            partner.refreshBox()
            return err(it)
        }

        portal.markChanged()
        partner.markChanged()
        refreshViewers(portal, partner)

        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun fixedShape(portal: PortalControllerBlockEntity): PortalShape? {
        portal.shape?.let { return it }

        if (!portal.boxReady && portal.level is ServerLevel) portal.refreshBox()
        if (portal.portalAxis != portal.orientation.front.axis) return null

        val box = portal.localAabb
        val inverse = portal.orientation.matrix.transpose()
        val size = inverse.transform(Vec3(box.xsize, box.ysize, box.zsize))
        val offset = inverse.transform(box.center.subtract(0.5, 0.5, 0.5))

        if (abs(size.x) <= 0.0 || abs(size.y) <= 0.0) return null
        return PortalShape(abs(size.x), abs(size.y), offset.x, offset.y, offset.z, abs(size.z))
    }

    @JvmStatic
    fun convertToFixed(portal: PortalControllerBlockEntity): PortalResult<Unit> {
        if (portal.shape != null) return PortalResult.Ok(Unit)
        val shape = fixedShape(portal) ?: return err(PortalFailure.INCOMPATIBLE)
        return setShape(portal, shape)
    }

    @JvmStatic
    fun relocate(portal: PortalControllerBlockEntity, pos: BlockPos): PortalResult<PortalControllerBlockEntity> {
        val level = portal.level as? ServerLevel ?: return err(PortalFailure.NOT_LOADED)
        requireServerThread(level)
        if (portal.isRemoved || level.getBlockEntity(portal.blockPos) !== portal) return err(PortalFailure.NOT_A_PORTAL)
        if (pos == portal.blockPos) return PortalResult.Ok(portal)
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) return err(PortalFailure.NOT_LOADED)
        if (!SablePortalMount.canHold(level, pos)) return err(PortalFailure.PLACE_FAILED)
        if (!level.getBlockState(pos).isAir) return err(PortalFailure.OCCUPIED)
        if (portal.linkMode != PortalLinkMode.PAIR || portal.isGunPortal || portal.animating || portal.contributions.isNotEmpty()) return err(PortalFailure.INCOMPATIBLE)

        val shape = fixedShape(portal) ?: return err(PortalFailure.INCOMPATIBLE)
        val oldPos = portal.blockPos
        val targetPos = portal.linkedPos
        val targetDim = portal.targetDim
        val partner = if (targetPos != null && targetDim != null) {
            find(level.server, targetDim, targetPos, load = true) ?: return err(PortalFailure.NOT_LOADED)
        } else null

        if (partner != null && (partner.linkedPos != oldPos || partner.targetDim != level.dimension())) {
            return err(PortalFailure.NOT_LINKED)
        }

        if (partner != null && !portal.mounted && !partner.mounted) {
            val toPartner = partner.blockPos.subtract(pos)
            if (!validLinkOffset(portal.orientation, toPartner) ||
                !validLinkOffset(partner.orientation, pos.subtract(partner.blockPos))
            ) return err(PortalFailure.OUT_OF_RANGE)
        }

        val movedShape = shape.reanchored(portal.orientation, oldPos, pos)

        if (shape.infinite && (movedShape.offsetRight != shape.offsetRight || movedShape.offsetUp != shape.offsetUp)) {
            return err(PortalFailure.INCOMPATIBLE)
        }

        if (maxOf(abs(movedShape.offsetRight), abs(movedShape.offsetUp), abs(movedShape.offsetFront)) > 64.0) {
            return err(PortalFailure.OUT_OF_RANGE)
        }
        val state = portal.blockState
        val data = portal.saveWithFullMetadata(level.registryAccess())
        val oldTags = tags(portal).toList()
        val keepLoaded = isKeepLoaded(portal)

        if (!level.setBlock(pos, state, Block.UPDATE_ALL)) return err(PortalFailure.PLACE_FAILED)
        val moved = level.getBlockEntity(pos) as? PortalControllerBlockEntity ?: run {
            level.removeBlock(pos, false)
            return err(PortalFailure.PLACE_FAILED)
        }

        try {
            moved.loadWithComponents(data, level.registryAccess())
        } catch (_: Exception) {
            level.removeBlock(pos, false)
            return err(PortalFailure.PLACE_FAILED)
        }

        moved.shape = movedShape
        moved.refreshBox()
        if (partner != null) aim(moved, partner)

        if (!level.removeBlock(oldPos, false)) {
            level.removeBlock(pos, false)
            return err(PortalFailure.PLACE_FAILED)
        }
        if (partner != null) {
            aim(partner, moved)
            partner.markChanged()
        }

        val index = PortalIndex.of(level.server)
        index.forget(PortalIndex.Key(level.dimension(), oldPos))
        index.forget(PortalIndex.Key(level.dimension(), pos))
        for (name in oldTags) tag(moved, name)
        if (keepLoaded) setKeepLoaded(moved, true)

        updateForced(level, index, ChunkPos(pos))
        updateForced(level, index, ChunkPos(oldPos))
        moved.markChanged()
        refreshViewers(*listOfNotNull(moved, partner).toTypedArray())
        return PortalResult.Ok(moved)
    }

    private fun validLinkOffset(orientation: PortalOrientation, offset: BlockPos): Boolean {
        val local = orientation.toCanonical(offset)
        return abs(local.x) <= MAX_LINK_OFFSET_XZ && abs(local.y) <= MAX_LINK_OFFSET_Y && abs(local.z) <= MAX_LINK_OFFSET_XZ
    }

    @JvmStatic
    fun setOrientation(portal: PortalControllerBlockEntity, orientation: PortalOrientation): PortalResult<Unit> {
        val level = portal.level as? ServerLevel ?: return err(PortalFailure.NOT_LOADED)
        requireServerThread(level)

        if (!orientation.isValid) return err(PortalFailure.INVALID_ORIENTATION)
        if (portal.animating || portal.contributions.isNotEmpty()) return err(PortalFailure.INCOMPATIBLE)
        val shape = fixedShape(portal) ?: return err(PortalFailure.INCOMPATIBLE)
        val partner = portal.partner()

        if (portal.linkedPos != null && partner == null) return err(PortalFailure.NOT_LOADED)

        if (partner != null && !portal.mounted && !partner.mounted && !validLinkOffset(orientation, partner.blockPos.subtract(portal.blockPos))) {
            return err(PortalFailure.OUT_OF_RANGE)
        }

        val oldState = portal.blockState
        val oldShape = portal.shape
        val oldShift = portal.shift
        val center = portal.portalBox.center
        val inverse = orientation.matrix.transpose()

        val offset = inverse.transform(portal.localVector(center.subtract(portal.controllerCenter)))
            .subtract(oldShift).subtract(0.0, 0.0, portal.planeOffset)

        if (maxOf(abs(offset.x), abs(offset.y), abs(offset.z)) > 64.0) return err(PortalFailure.OUT_OF_RANGE)

        val state = oldState.setValue(PortalControllerBlock.FRONT, orientation.front)
            .setValue(PortalControllerBlock.TOP, orientation.top)
            .setValue(PortalControllerBlock.MIRRORED, orientation.mirrored)

        portal.reorient(state)
        portal.shape = shape.copy(offsetRight = offset.x, offsetUp = offset.y, offsetFront = offset.z)
        portal.refreshBox()

        val failure = partner?.let { checkCompatible(portal, it) }

        if (failure != null) {
            portal.reorient(oldState)
            portal.shape = oldShape
            portal.refreshBox()
            portal.markChanged()
            return err(failure)
        }

        portal.markChanged()
        refreshViewers(*listOfNotNull(portal, partner).toTypedArray())
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun rotatePitch(portal: PortalControllerBlockEntity, quarterTurns: Int): PortalResult<Unit> {
        val o = portal.orientation
        val right = o.right

        val axis = when {
            right.x != 0 -> Direction.Axis.X
            right.y != 0 -> Direction.Axis.Y
            else -> Direction.Axis.Z
        }

        val sign = right.x + right.y + right.z
        return rotateOrientation(portal, axis, quarterTurns * sign)
    }

    @JvmStatic
    fun rotateYaw(portal: PortalControllerBlockEntity, quarterTurns: Int): PortalResult<Unit> =
        rotateOrientation(portal, Direction.Axis.Y, quarterTurns)

    private fun rotateOrientation(
        portal: PortalControllerBlockEntity, axis: Direction.Axis, quarterTurns: Int,
    ): PortalResult<Unit> {
        (val front, val top, val mirrored) = portal.orientation
        fun rotate(direction: Direction): Direction {
            var d = direction
            if (d.axis != axis) repeat(Math.floorMod(quarterTurns, 4)) { d = d.getClockWise(axis) }
            return d
        }
        return setOrientation(portal, PortalOrientation(rotate(front), rotate(top), mirrored))
    }

    @JvmStatic
    fun setShift(portal: PortalControllerBlockEntity, shift: Vec3): PortalResult<Unit> {
        portal.level?.let(::requireServerThread)
        if (portal.animating || portal.contributions.isNotEmpty()) return err(PortalFailure.INCOMPATIBLE)
        portal.shift = shift
        portal.markChanged()
        refreshViewers(*listOfNotNull(portal, portal.partner()).toTypedArray())
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    @JvmOverloads
    fun setRenderingOptions(portal: PortalControllerBlockEntity, hideSelf: Boolean, interpolation: Boolean = false) {
        portal.level?.let(::requireServerThread)
        portal.noSelfRender = hideSelf
        portal.interpolateGeometry = interpolation
        portal.markChanged()
    }

    /**
     * For rooms where portals show other portals in many directions.
     */
    @JvmStatic
    fun setDeepRecursion(portal: PortalControllerBlockEntity, enabled: Boolean) {
        portal.level?.let(::requireServerThread)
        if (portal.deepView == enabled) return
        portal.deepView = enabled
        portal.markChanged()
    }

    /** Without [fog], a recursion through [portal] ends in a picture of itself and looks endless. */
    @JvmStatic
    fun setRecursionFog(portal: PortalControllerBlockEntity, fog: Boolean) {
        portal.level?.let(::requireServerThread)
        if (portal.noFog == !fog) return
        portal.noFog = !fog
        portal.markChanged()
    }

    @JvmStatic
    fun setShape(portal: PortalControllerBlockEntity, shape: PortalShape?): PortalResult<Unit> {
        portal.level?.let(::requireServerThread)
        val partner = portal.partner()
        val old = portal.shape
        portal.shape = shape
        portal.refreshBox()

        if (partner != null) {
            checkCompatible(portal, partner)?.let {
                portal.shape = old
                portal.refreshBox()
                return err(it)
            }
        }

        portal.markChanged()
        partner?.markChanged()
        refreshViewers(*listOfNotNull(portal, partner).toTypedArray())
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun setPairShape(portal: PortalControllerBlockEntity, shape: PortalShape): PortalResult<Unit> {
        val partner = portal.partner() ?: return setShape(portal, shape)
        portal.level?.let(::requireServerThread)
        val oldA = portal.shape
        val oldB = partner.shape
        val otherShape = fixedShape(partner) ?: return err(PortalFailure.INCOMPATIBLE)
        portal.shape = shape
        partner.shape = otherShape.copy(width = shape.width, height = shape.height, infinite = shape.infinite)

        portal.refreshBox()
        partner.refreshBox()

        checkCompatible(portal, partner)?.let {
            portal.shape = oldA; portal.refreshBox()
            partner.shape = oldB; partner.refreshBox()
            return err(it)
        }

        portal.markChanged()
        partner.markChanged()
        refreshViewers(portal, partner)
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun setSide(portal: PortalControllerBlockEntity, side: PortalSide) {
        portal.level?.let(::requireServerThread)
        if (portal.side == side) return
        portal.side = side
        portal.markChanged()
        refreshViewers(*listOfNotNull(portal, portal.partner()).toTypedArray())
    }

    @JvmStatic
    fun setPairSide(portal: PortalControllerBlockEntity, side: PortalSide) {
        setSide(portal, side)
        portal.partner()?.let { setSide(it, side) }
    }

    @JvmStatic
    fun rotation(portal: PortalControllerBlockEntity): PortalRotation = portal.obbRotation

    @JvmStatic
    fun setRotation(portal: PortalControllerBlockEntity, rotation: PortalRotation): PortalResult<Unit> {
        portal.level?.let(::requireServerThread)
        if (!rotation.pitch.isFinite() || !rotation.yaw.isFinite() || !rotation.roll.isFinite())
            return err(PortalFailure.INVALID_ORIENTATION)
        portal.rotateAperture = true
        portal.orientedCollision = true
        portal.obbRotation = rotation
        portal.keepFrameForInterpolation()
        portal.markChanged()
        val partner = portal.partner()
        partner?.markChanged()
        refreshViewers(*listOfNotNull(portal, partner).toTypedArray())
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun setRoll(portal: PortalControllerBlockEntity, roll: Float): PortalResult<Unit> {
        portal.level?.let(::requireServerThread)
        val old = portal.roll
        if (old == roll) return PortalResult.Ok(Unit)
        portal.roll = roll
        val partner = portal.partner()
        if (partner != null) {
            checkCompatible(portal, partner)?.let {
                portal.roll = old
                return err(it)
            }
        }
        portal.markChanged()
        partner?.markChanged()
        refreshViewers(*listOfNotNull(portal, partner).toTypedArray())
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun setVisible(portal: PortalControllerBlockEntity, visible: Boolean) {
        portal.level?.let(::requireServerThread)
        if (portal.noRender == !visible) return
        portal.noRender = !visible
        portal.markChanged()
    }

    @JvmStatic
    fun setPassThrough(portal: PortalControllerBlockEntity, passThrough: Boolean) {
        portal.level?.let(::requireServerThread)
        if (portal.passThrough == passThrough) return
        portal.passThrough = passThrough
        portal.markChanged()
    }

    /** Enable exact cross-portal block collision for non-axis-aligned transforms. */
    @JvmStatic
    fun setOrientedCollision(portal: PortalControllerBlockEntity, enabled: Boolean) {
        portal.level?.let(::requireServerThread)
        if (portal.orientedCollision == enabled) return
        portal.orientedCollision = enabled
        portal.markChanged()
    }

    /** Set an independent passthrough volume. null restores aperture-based collision removal. */
    @JvmStatic
    fun setThicknessBox(portal: PortalControllerBlockEntity, box: PortalThicknessBox?) {
        portal.level?.let(::requireServerThread)
        if (portal.thicknessBox == box) return
        portal.thicknessBox = box
        portal.markChanged()
    }

    @JvmStatic
    fun setPlaneOffset(portal: PortalControllerBlockEntity, offset: Double): PortalResult<Unit> {
        portal.level?.let(::requireServerThread)
        val old = portal.planeOffset
        portal.planeOffset = offset
        val partner = portal.partner()
        if (partner != null) {
            checkCompatible(portal, partner)?.let {
                portal.planeOffset = old
                return err(it)
            }
        }
        portal.markChanged()
        partner?.markChanged()
        refreshViewers(*listOfNotNull(portal, partner).toTypedArray())
        return PortalResult.Ok(Unit)
    }

    @JvmStatic
    fun setKeepLoaded(portal: PortalControllerBlockEntity, keep: Boolean): Boolean {
        val level = portal.level as? ServerLevel ?: return false
        requireServerThread(level)
        val index = PortalIndex.of(level.server)
        val key = keyOf(portal) ?: return false
        index.setKeepLoaded(key, keep)
        updateForced(level, index, ChunkPos(portal.blockPos))
        return true
    }

    @JvmStatic
    fun isKeepLoaded(portal: PortalControllerBlockEntity): Boolean {
        val server = portal.level?.server ?: return false
        return PortalIndex.of(server).isKeepLoaded(keyOf(portal) ?: return false)
    }

    @JvmStatic
    fun setPairKeepLoaded(portal: PortalControllerBlockEntity, keep: Boolean) {
        setKeepLoaded(portal, keep)
        portal.partner()?.let { setKeepLoaded(it, keep) }
    }

    private fun updateForced(level: ServerLevel, index: PortalIndex, chunk: ChunkPos) {
        val dim = level.dimension()
        val wanted = index.keepLoadedIn(dim, chunk)
        val forced = level.forcedChunks.contains(chunk.toLong())
        if (wanted && !forced) {
            level.setChunkForced(chunk.x, chunk.z, true)
            index.setOwned(dim, chunk, true)
        } else if (!wanted && forced && index.owns(dim, chunk)) {
            level.setChunkForced(chunk.x, chunk.z, false)
            index.setOwned(dim, chunk, false)
        } else if (!wanted) {
            index.setOwned(dim, chunk, false)
        }
    }

    private fun reapplyKeepLoaded(server: MinecraftServer) {
        val index = PortalIndex.of(server)
        for ((dim, pos) in index.keepLoadedEntries().toList()) {
            val level = server.getLevel(dim) ?: continue
            updateForced(level, index, ChunkPos(pos))
        }
    }

    @JvmStatic
    fun refreshViewers(vararg portals: PortalControllerBlockEntity) {
        val server = portals.firstNotNullOfOrNull { it.level?.server } ?: return
        val reach = (server.playerList.viewDistance + 1) * 16.0

        val players = LinkedHashSet<ServerPlayer>()
        for (p in portals) {
            val level = p.level as? ServerLevel ?: continue
            val box = p.worldAabb
            for (player in level.players()) {
                if (box.distanceToSqr(player.eyePosition) <= reach * reach) players += player
            }
        }
        for (player in players) FarChunkSender.refreshNow(player)
    }

    @JvmStatic
    fun refreshPlayers(level: ServerLevel) {
        for (player in level.players()) FarChunkSender.refreshNow(player)
    }

    @JvmStatic
    fun teleport(entity: Entity, from: PortalControllerBlockEntity): PortalResult<Entity> {
        val level = from.level as? ServerLevel ?: return err(PortalFailure.NOT_LOADED)
        requireServerThread(level)
        val to = PortalRoutes.partner(level.server, from, entity as? ServerPlayer) ?: return err(PortalFailure.NOT_LINKED)
        val transform = from.transformTo(to) ?: return err(PortalFailure.INCOMPATIBLE)
        val dest = to.level as? ServerLevel ?: return err(PortalFailure.NOT_LOADED)
        if (!from.hasOpenAperture || !allowsTeleport(entity, from, to)) return err(PortalFailure.FILTERED)

        (val pos1 = pos, val yaw, val pitch, val motion1 = motion) = PortalTeleport.map(entity, transform)
        val exit = to.portalPlane
        val side =
            PortalExitSpot.sideOf(exit, transform.point(entity.eyePosition), transform.vector(entity.deltaMovement))
        val pos = PortalTeleport.findExitPlacement(dest, entity, pos1, exit, side, allowOutsideAperture = from.hasIndependentSize(to))
            ?: return err(PortalFailure.NO_ROOM)
        val motion = PortalFling.exitVelocity(entity, motion1, exit, side)

        val moved: Entity = when {
            entity is ServerPlayer -> {
                entity.teleportTo(dest, pos.x, pos.y, pos.z, yaw, pitch)
                PortalRoutes.entered(entity, from, to)
                entity
            }

            dest !== level -> entity.changeDimension(
                DimensionTransition(dest, pos, motion, yaw, pitch, DimensionTransition.DO_NOTHING)
            ) ?: return err(PortalFailure.NO_ROOM)

            else -> {
                if (!entity.teleportTo(
                        level,
                        pos.x,
                        pos.y,
                        pos.z,
                        EnumSet.noneOf(RelativeMovement::class.java),
                        yaw,
                        pitch
                    )
                ) {
                    return err(PortalFailure.NO_ROOM)
                }
                entity
            }
        }
        moved.fallDistance = 0f
        moved.deltaMovement = motion
        moved.hurtMarked = true
        fireTeleported(moved, from, to)
        return PortalResult.Ok(moved)
    }

    @JvmStatic
    fun portalsIn(level: Level): Iterable<PortalControllerBlockEntity> =
        if (level is ServerLevel) ServerPortalRegistry.of(level) else ClientPortalRegistry.snapshot(level)

    @JvmStatic
    fun transform(portal: PortalControllerBlockEntity): PortalTransform? =
        portal.partner()?.let { portal.transformTo(it) }

    @JvmStatic
    fun acceptsFrom(portal: PortalControllerBlockEntity, at: Vec3): Boolean {
        if (!portal.hasOpenAperture) return false
        val step = portal.planeForward.axisDirection.step
        val open = when (portal.side) {
            PortalSide.BOTH -> return true
            PortalSide.FRONT -> step
            PortalSide.BACK -> -step
        }
        return portal.portalPlane.signedDistance(at) * open > 0.0
    }

    @JvmRecord
    data class RaySegment(val level: Level, val from: Vec3, val to: Vec3, val via: PortalControllerBlockEntity?)

    class RayResult(
        val hit: HitResult,
        val level: Level,
        val segments: List<RaySegment>,
        val portals: List<PortalControllerBlockEntity>,
        val distance: Double,
    ) {
        val missed: Boolean get() = hit.type == HitResult.Type.MISS
        val throughPortal: Boolean get() = portals.isNotEmpty()
    }

    @JvmStatic
    @JvmOverloads
    fun raycast(
        level: Level,
        from: Vec3,
        direction: Vec3,
        maxDistance: Double,
        block: ClipContext.Block = ClipContext.Block.OUTLINE,
        fluid: ClipContext.Fluid = ClipContext.Fluid.NONE,
        source: Entity? = null,
        entities: Predicate<Entity>? = null,
        maxPortals: Int = 8,
        respectOneWay: Boolean = true,
    ): RayResult {
        val collision = if (source != null) CollisionContext.of(source) else CollisionContext.empty()
        val segments = ArrayList<RaySegment>()
        val passed = ArrayList<PortalControllerBlockEntity>()

        var lvl = level
        var start = from
        var dir = direction.normalize()
        var left = maxDistance
        var travelled = 0.0
        var via: PortalControllerBlockEntity? = null

        while (true) {
            val end = start.add(dir.scale(left))

            var portal: PortalControllerBlockEntity? = null
            var partner: PortalControllerBlockEntity? = null
            var transform: PortalTransform? = null
            var nearest = Double.MAX_VALUE
            if (passed.size < maxPortals && left > 0.0) {
                for (p in portalsIn(lvl)) {
                    if (p === via || p.isRemoved || (respectOneWay && p.exitOnly)) continue
                    val plane = p.portalPlane
                    val d0 = plane.signedDistance(start)
                    val d1 = plane.signedDistance(end)
                    if (d0 == 0.0 || d0 * d1 >= 0.0) continue
                    val f = d0 / (d0 - d1)
                    if (f >= nearest || !acceptsFrom(p, start) || !plane.crosses(start, end)) continue

                    val b = when {
                        lvl is ServerLevel -> PortalRoutes.partner(lvl.server, p, source as? ServerPlayer)
                        lvl.isClientSide -> PortalRouteClient.partner(p, source is net.minecraft.world.entity.player.Player)
                        else -> p.partner()
                    } ?: continue

                    val t = p.transformTo(b) ?: continue
                    nearest = f; portal = p; partner = b; transform = t
                }
            }

            val limit = if (portal != null) start.lerp(end, nearest) else end
            var hit: HitResult? = clipIgnoring(
                lvl,
                start,
                limit,
                block,
                fluid,
                collision,
                via?.worldAabb
            ).takeIf { it.type != HitResult.Type.MISS }
            if (entities != null) {
                val reach = hit?.location ?: limit
                val e = ProjectileUtil.getEntityHitResult(
                    lvl, source, start, reach, AABB(start, reach).inflate(1.0), entities.and { it !== source })
                if (e != null && (hit == null || e.location.distanceToSqr(start) < hit.location.distanceToSqr(start))) {
                    hit = e
                }
            }

            if (hit != null) {
                segments += RaySegment(lvl, start, hit.location, via)
                return RayResult(hit, lvl, segments, passed, travelled + start.distanceTo(hit.location))
            }
            segments += RaySegment(lvl, start, limit, via)

            val nextLevel = partner?.level
            if (portal == null || transform == null || nextLevel == null) {
                val miss =
                    BlockHitResult.miss(limit, Direction.getNearest(-dir.x, -dir.y, -dir.z), BlockPos.containing(limit))
                return RayResult(miss, lvl, segments, passed, travelled + start.distanceTo(limit))
            }

            val step = start.distanceTo(limit)
            travelled += step
            left -= step
            passed += portal
            start = transform.point(limit)
            dir = transform.vector(dir).normalize()
            lvl = nextLevel
            via = partner
        }
    }

    private fun clipIgnoring(
        level: Level, from: Vec3, to: Vec3, block: ClipContext.Block, fluid: ClipContext.Fluid,
        collision: CollisionContext, ignore: AABB?,
    ): BlockHitResult {
        val d = to.subtract(from)
        fun miss() = BlockHitResult.miss(to, Direction.getNearest(-d.x, -d.y, -d.z), BlockPos.containing(to))
        if (d.lengthSqr() < 1e-12) return miss()
        return BlockGetter.traverseBlocks(from, to, Unit, { _, mutable ->
            if (ignore != null && ignore.contains(mutable.center)) return@traverseBlocks null
            val pos = mutable.immutable()
            val state = level.getBlockState(pos)
            val fluidState = level.getFluidState(pos)
            val blockHit =
                level.clipWithInteractionOverride(from, to, pos, block.get(state, level, pos, collision), state)
            val fluidHit = if (fluid.canPick(fluidState)) fluidState.getShape(level, pos).clip(from, to, pos) else null
            when {
                blockHit == null -> fluidHit
                fluidHit == null -> blockHit
                from.distanceToSqr(fluidHit.location) < from.distanceToSqr(blockHit.location) -> fluidHit
                else -> blockHit
            }
        }, { miss() }) ?: miss()
    }

    private val filters = CopyOnWriteArrayList<TeleportFilter>()
    private val rules = CopyOnWriteArrayList<TeleportRule>()
    private val clientRules = CopyOnWriteArrayList<TeleportRule>()

    /** Client prediction requires the same pure rule to be registered on both sides. */
    @JvmStatic
    @JvmOverloads
    fun addTeleportRule(predictOnClient: Boolean = false, rule: TeleportRule) {
        rules.addIfAbsent(rule)
        if (predictOnClient) clientRules.addIfAbsent(rule)
    }

    @JvmStatic
    fun removeTeleportRule(rule: TeleportRule) {
        rules.remove(rule)
        clientRules.remove(rule)
    }

    @JvmStatic
    @JvmOverloads
    fun teleportDecision(entity: Entity, from: PortalControllerBlockEntity, to: PortalControllerBlockEntity,
                         face: Direction? = null): TeleportDecision {
        val client = entity.level().isClientSide
        var decision = TeleportDecision.ALLOW
        for (rule in if (client) clientRules else rules) {
            when (rule.decide(entity, from, to, face)) {
                TeleportDecision.STOP_AT_PLANE -> return TeleportDecision.STOP_AT_PLANE
                TeleportDecision.REJECT -> decision = TeleportDecision.REJECT
                TeleportDecision.ALLOW -> Unit
            }
        }
        if (!client && decision == TeleportDecision.ALLOW && !filters.all { it.allow(entity, from, to) }) {
            return TeleportDecision.REJECT
        }
        return decision
    }

    private val listeners = CopyOnWriteArrayList<TeleportListener>()
    private val createdListeners = CopyOnWriteArrayList<PortalListener>()
    private val removedListeners = CopyOnWriteArrayList<PortalListener>()
    private val linkListeners = CopyOnWriteArrayList<LinkListener>()
    private val unlinkListeners = CopyOnWriteArrayList<PortalListener>()

    @JvmStatic
    fun addTeleportFilter(filter: TeleportFilter) {
        filters += filter
    }

    @JvmStatic
    fun removeTeleportFilter(filter: TeleportFilter) {
        filters -= filter
    }

    @JvmStatic
    fun addTeleportListener(listener: TeleportListener) {
        listeners += listener
    }

    @JvmStatic
    fun removeTeleportListener(listener: TeleportListener) {
        listeners -= listener
    }

    @JvmStatic
    fun addCreatedListener(listener: PortalListener) {
        createdListeners += listener
    }

    @JvmStatic
    fun removeCreatedListener(listener: PortalListener) {
        createdListeners -= listener
    }

    @JvmStatic
    fun addRemovedListener(listener: PortalListener) {
        removedListeners += listener
    }

    @JvmStatic
    fun removeRemovedListener(listener: PortalListener) {
        removedListeners -= listener
    }

    @JvmStatic
    fun addLinkListener(listener: LinkListener) {
        linkListeners += listener
    }

    @JvmStatic
    fun removeLinkListener(listener: LinkListener) {
        linkListeners -= listener
    }

    @JvmStatic
    fun addUnlinkListener(listener: PortalListener) {
        unlinkListeners += listener
    }

    @JvmStatic
    fun removeUnlinkListener(listener: PortalListener) {
        unlinkListeners -= listener
    }

    @JvmStatic
    fun allowsTeleport(entity: Entity, from: PortalControllerBlockEntity, to: PortalControllerBlockEntity): Boolean =
        teleportDecision(entity, from, to) == TeleportDecision.ALLOW

    @JvmStatic
    fun fireTeleported(entity: Entity, from: PortalControllerBlockEntity, to: PortalControllerBlockEntity) {
        if (entity is ServerPlayer) PortalPlayerSnapPacket.notifyObservers(entity)
        for (l in listeners) l.onTeleported(entity, from, to)
    }

    private fun serverOf(portal: PortalControllerBlockEntity): MinecraftServer? {
        val level = portal.level as? ServerLevel ?: return null
        requireServerThread(level)
        return level.server
    }

    private fun requireServerThread(level: Level) {
        val server = level.server ?: throw IllegalStateException("PortalApi is server-side only (got a client level)")
        check(server.isSameThread) { "PortalApi must be called on the server thread, not ${Thread.currentThread().name}" }
    }

    private fun aim(from: PortalControllerBlockEntity, to: PortalControllerBlockEntity) {
        val fromDim = from.level!!.dimension()
        val toDim = to.level!!.dimension()
        from.linked = from.orientation.toCanonical(to.blockPos.subtract(from.blockPos))
        from.linkedDim = toDim.takeIf { it != fromDim }
    }

    private fun clear(portal: PortalControllerBlockEntity) {
        portal.linked = null
        portal.linkedDim = null
        portal.exitOnly = false
        portal.markChanged()
    }

    private fun err(f: PortalFailure) = PortalResult.Err(f)
}

