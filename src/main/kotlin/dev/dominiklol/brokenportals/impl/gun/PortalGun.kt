package dev.dominiklol.brokenportals.impl.gun

import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.GlobalPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import net.thebrokenscript.brokencore.api.dsl.clipRangeless
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.api.PortalShape
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.compat.simulated.PortalSubLevelGuard
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlock
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalMask
import dev.dominiklol.brokenportals.impl.item.PortalGunItem
import dev.dominiklol.brokenportals.impl.registry.BPBlocks
import software.bernie.geckolib.animatable.GeoItem
import java.util.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@ForceRuntimeInit
object PortalGun {
    const val BLACK = 0
    const val RED = 1

    const val COOLDOWN_TICKS = 12
    private const val MIN_SERVER_INTERVAL = 3L

    private const val SURFACE_GAP = 0.002

    private const val WALL_THICKNESS = 6.0

    private const val WIDTH = 1.45
    private const val HEIGHT = 2.0
    private const val VALIDATE_TICKS = 10

    private const val MAX_BUMP = 1.1
    private const val OTHER_PORTAL_GAP = 0.1
    private const val SAME_PLANE = 1.0e-3

    private const val CLEARANCE = 0.5

    private val MASK = PortalMask.Image(PortalsMod.id("mask/portal_gun_mask.png"))

    private val LOGGER = LogUtils.getLogger()

    private val lastFire = HashMap<UUID, Long>()
    private val heldSlot = HashMap<UUID, Int>()

    init {
        PlatformUtil.onServerTickEnd { server ->
            playEquip(server)
            if (server.tickCount % VALIDATE_TICKS == 0) validateAll(server)
        }
    }

    @JvmStatic
    fun outward(be: PortalControllerBlockEntity): Direction =
        if (be.gunColor == BLACK) be.orientation.front else be.orientation.front.opposite

    private fun playEquip(server: MinecraftServer) {
        val players = server.playerList.players
        for (player in players) {
            if (player.mainHandItem.item !is PortalGunItem) {
                heldSlot.remove(player.uuid)
                continue
            }
            val slot = player.inventory.selected
            if (heldSlot.put(player.uuid, slot) != slot) animate(player, "Equip")
        }
        if (heldSlot.size > players.size) heldSlot.keys.retainAll(players.mapTo(HashSet()) { it.uuid })
    }

    private fun animate(player: ServerPlayer, animation: String) {
        val gun = player.mainHandItem.item as? PortalGunItem ?: return
        val id = GeoItem.getOrAssignId(player.mainHandItem, player.serverLevel())
        gun.triggerAnim<PortalGunItem>(player, id, "action_controller", animation)
    }


    private fun use(player: ServerPlayer): Boolean {
        if (player.mainHandItem.item !is PortalGunItem || player.isSpectator) return false
        val now = player.serverLevel().gameTime
        if (now - (lastFire[player.uuid] ?: (Long.MIN_VALUE / 2)) < MIN_SERVER_INTERVAL) return false
        lastFire[player.uuid] = now
        return true
    }

    fun reset(player: ServerPlayer) {
        if (!use(player)) return
        animate(player, "Reset")

        val level = player.serverLevel()
        level.playSound(
            null, player.x, player.eyeY, player.z, SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.35f, 1.9f
        )

        val server = level.server
        val data = PortalGunData.get(server)
        for (color in BLACK..RED) {
            val pos = data.get(player.uuid, color) ?: continue
            val portal = find(server, pos, color)
            val at = portal?.portalPlane?.center
            remove(server, pos, color)
            data.set(player.uuid, color, null)
            (portal?.level as? ServerLevel)?.let { fizzle(it, at ?: Vec3.atCenterOf(pos.pos())) }
        }
    }

    fun fire(player: ServerPlayer, color: Int) {
        if (color != BLACK && color != RED) return
        if (!use(player)) return

        val level = player.serverLevel()
        val server = level.server
        val data = PortalGunData.get(server)

        animate(player, "Shoot")

        level.playSound(
            null, player.x, player.eyeY, player.z, SoundEvents.ENDER_EYE_LAUNCH, SoundSource.PLAYERS,
            0.6f, if (color == BLACK) 1.5f else 1.15f
        )

        val eye = player.eyePosition
        val hit = level.clipRangeless(eye, player.lookAngle, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())
        if (hit.type != HitResult.Type.BLOCK) return

        val old = data.get(player.uuid, color)
        val other = data.get(player.uuid, 1 - color)

        val own = old?.takeIf { it.dimension() == level.dimension() }?.pos()
        val placement = placementFor(level, player, hit.direction, surfacePoint(level, eye, player.lookAngle, hit), color, own)
        if (placement == null || PortalSubLevelGuard.inSubLevel(level, placement.base)) {
            fizzle(level, hit.location)
            return
        }

        old?.let { remove(server, it, color) }

        val state = BPBlocks.PORTAL_CONTROLLER.get().defaultBlockState()
            .setValue(PortalControllerBlock.FRONT, placement.front)
            .setValue(PortalControllerBlock.TOP, placement.top)
            .setValue(PortalControllerBlock.MIRRORED, false)
        if (!level.setBlock(placement.base, state, Block.UPDATE_ALL)) {
            data.set(player.uuid, color, null)
            fizzle(level, hit.location)
            return
        }
        val be = level.getBlockEntity(placement.base) as? PortalControllerBlockEntity ?: run {
            data.set(player.uuid, color, null)
            return
        }

        be.gunColor = color
        be.side = if (color == BLACK) PortalSide.FRONT else PortalSide.BACK
        be.passThrough = true
        applyOval(be, placement.center)
        be.markChanged()
        data.set(player.uuid, color, GlobalPos.of(level.dimension(), placement.base))

        other?.let { find(server, it, 1 - color) }?.let { link(be, it) }

        level.playSound(
            null, placement.base, SoundEvents.ENDERMAN_TELEPORT, SoundSource.BLOCKS,
            0.4f, if (color == BLACK) 1.7f else 1.35f
        )
    }

    private fun applyOval(be: PortalControllerBlockEntity, center: Vec3) {
        val offset = be.orientation.matrix.transpose().transform(
            center.add(normal(outward(be)).scale(SURFACE_GAP)).subtract(Vec3.atCenterOf(be.blockPos))
        )
        be.shape = PortalShape(WIDTH, HEIGHT, offset.x, offset.y, offset.z, thickness = WALL_THICKNESS)
        be.apertureMask = MASK
    }

    private fun normal(d: Direction) = Vec3(d.stepX.toDouble(), d.stepY.toDouble(), d.stepZ.toDouble())

    private class Placement(val base: BlockPos, val center: Vec3, val front: Direction, val top: Direction)

    private fun surfacePoint(level: ServerLevel, eye: Vec3, look: Vec3, hit: BlockHitResult): Vec3 {
        val axis = hit.direction.axis
        val front = hit.direction.axisDirection == Direction.AxisDirection.POSITIVE
        val near = hit.location.get(axis)
        val face = level.getBlockState(hit.blockPos).getCollisionShape(level, hit.blockPos).toAabbs()
            .map { it.move(hit.blockPos) }.map { if (front) it.max(axis) else it.min(axis) }
            .minByOrNull { abs(it - near) } ?: return hit.location

        val speed = look.get(axis)
        val t = (face - eye.get(axis)) / speed
        val at = if (abs(speed) > 1.0e-6 && t > 0.0) eye.add(look.scale(t)) else hit.location

        return Vec3(
            if (axis == Direction.Axis.X) face else at.x,
            if (axis == Direction.Axis.Y) face else at.y,
            if (axis == Direction.Axis.Z) face else at.z,
        )
    }

    private fun refused(reason: String): Nothing? {
        LOGGER.debug("[portal] Portal gun: {}", reason)
        return null
    }

    private fun placementFor(
        level: ServerLevel, player: ServerPlayer, n: Direction, at: Vec3, color: Int, own: BlockPos?,
    ): Placement? {
        val top = if (n.axis.isHorizontal) Direction.UP else player.direction
        val wall = Wall(level, at, n, top)
        if (!wall.scan(MAX_BUMP)) return refused("blocks around $at are not loaded")

        for (portal in PortalApi.loaded(level)) {
            if (portal.isInfinite || portal.blockPos == own) continue
            val plane = portal.portalPlane
            if (!plane.oriented && plane.axis == n.axis && abs(wall.height(plane.center)) < 0.1) {
                wall.blocked += wall.area(plane.box, OTHER_PORTAL_GAP)
            }
        }

        (val u, val v) = PortalGunFit.find(wall.u, wall.v, WIDTH, HEIGHT, MAX_BUMP, wall.solid, wall.blocked)
            ?: return refused("no room at $at facing $n (${wall.solid.size} surfaces, ${wall.blocked.size} obstacles)")
        val center = wall.point(u, v)
        val base = anchor(level, center, n, top, own) ?: return refused("no free block for the controller at $center")
        return Placement(base, center, if (color == BLACK) n else n.opposite, top)
    }

    private fun anchor(level: ServerLevel, center: Vec3, n: Direction, top: Direction, own: BlockPos?): BlockPos? {
        val across = normal(lateral(n, top))
        val cells = LinkedHashSet<BlockPos>()
        for (layer in doubleArrayOf(0.01, 1.01)) for (v in doubleArrayOf(0.0, -0.5, 0.5, -0.99, 0.99)) {
            for (u in doubleArrayOf(0.0, -0.7, 0.7)) cells += BlockPos.containing(
                center.add(normal(n).scale(layer)).add(normal(top).scale(v)).add(across.scale(u))
            )
        }
        return cells.firstOrNull {
            val state = level.getBlockState(it)
            it == own || (level.isInWorldBounds(it) && state.canBeReplaced() && state.fluidState.isEmpty && level.getBlockEntity(it) == null)
        }
    }

    private fun lateral(n: Direction, top: Direction): Direction {
        val axis = Direction.Axis.entries.first { it != n.axis && it != top.axis }
        return Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE)
    }

    private class Wall(private val level: ServerLevel, private val at: Vec3, private val n: Direction, top: Direction) {
        private val vAxis = top.axis
        private val uAxis = lateral(n, top).axis
        val u = at.get(uAxis)
        val v = at.get(vAxis)
        val solid = ArrayList<PortalGunFit.Area>()
        val blocked = ArrayList<PortalGunFit.Area>()

        fun height(p: Vec3) = (p.get(n.axis) - at.get(n.axis)) * n.axisDirection.step

        fun area(box: AABB, grow: Double = 0.0) = PortalGunFit.Area(
            box.min(uAxis) - grow, box.min(vAxis) - grow, box.max(uAxis) + grow, box.max(vAxis) + grow
        )

        fun point(u: Double, v: Double): Vec3 {
            fun c(axis: Direction.Axis) = when (axis) {
                uAxis -> u
                vAxis -> v
                else -> at.get(axis)
            }
            return Vec3(c(Direction.Axis.X), c(Direction.Axis.Y), c(Direction.Axis.Z))
        }

        fun scan(margin: Double): Boolean {
            val u0 = u - WIDTH / 2 - margin
            val u1 = u + WIDTH / 2 + margin
            val v0 = v - HEIGHT / 2 - margin
            val v1 = v + HEIGHT / 2 + margin
            val out = normal(n)
            val a = BlockPos.containing(point(u0, v0).subtract(out.scale(0.01)))
            val b = BlockPos.containing(point(u1, v1).add(out.scale(CLEARANCE)))
            for (cell in BlockPos.betweenClosed(a, b)) {
                if (!level.isLoaded(cell)) return false
                val state = level.getBlockState(cell)
                if (!state.fluidState.isEmpty) {
                    val block = AABB(cell)
                    if (heights(block).second > SAME_PLANE) blocked += area(block)
                }
                val shape = state.getCollisionShape(level, cell)
                if (shape.isEmpty) continue
                for (part in shape.toAabbs()) {
                    val box = part.move(cell)
                    val [low, high] = heights(box)
                    if (abs(high) <= SAME_PLANE) solid += area(box)
                    else if (high > SAME_PLANE && low < CLEARANCE) blocked += area(box)
                }
            }
            return true
        }

        private fun heights(box: AABB): Pair<Double, Double> {
            val a = (box.min(n.axis) - at.get(n.axis)) * n.axisDirection.step
            val b = (box.max(n.axis) - at.get(n.axis)) * n.axisDirection.step
            return min(a, b) to max(a, b)
        }
    }

    private fun stillFits(level: ServerLevel, be: PortalControllerBlockEntity): Boolean? {
        val n = outward(be)
        val center = be.portalPlane.center.subtract(normal(n).scale(SURFACE_GAP))
        val wall = Wall(level, center, n, be.orientation.top)
        if (!wall.scan(0.0)) return null
        return PortalGunFit.fits(PortalGunFit.area(wall.u, wall.v, WIDTH, HEIGHT), wall.solid, wall.blocked)
    }

    private fun link(a: PortalControllerBlockEntity, b: PortalControllerBlockEntity) {
        val aDim = a.level?.dimension() ?: return
        val bDim = b.level?.dimension() ?: return
        a.linked = a.orientation.toCanonical(b.blockPos.subtract(a.blockPos))
        a.linkedDim = bDim.takeIf { it != aDim }
        b.linked = b.orientation.toCanonical(a.blockPos.subtract(b.blockPos))
        b.linkedDim = aDim.takeIf { it != bDim }
        a.markChanged()
        b.markChanged()
    }

    private fun find(server: MinecraftServer, gp: GlobalPos, color: Int): PortalControllerBlockEntity? {
        val level = server.getLevel(gp.dimension()) ?: return null
        level.getChunk(gp.pos())
        return (level.getBlockEntity(gp.pos()) as? PortalControllerBlockEntity)?.takeIf { it.gunColor == color }
    }

    private fun remove(server: MinecraftServer, gp: GlobalPos, color: Int) {
        val be = find(server, gp, color) ?: return
        val level = be.level as? ServerLevel ?: return
        unlinkPartner(server, be)
        level.setBlock(be.blockPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
    }

    private fun unlinkPartner(server: MinecraftServer, be: PortalControllerBlockEntity) {
        val target = be.linkedPos ?: return
        val level = server.getLevel(be.targetDim ?: return) ?: return
        if (!level.isLoaded(target)) return
        val other = level.getBlockEntity(target) as? PortalControllerBlockEntity ?: return
        if (other.linkedPos == be.blockPos && other.targetDim == be.level?.dimension()) {
            other.linked = null
            other.linkedDim = null
            other.markChanged()
        }
    }

    private fun validateAll(server: MinecraftServer) {
        val data = PortalGunData.get(server)
        for ([uuid, slots] in data.portals.entries.toList()) {
            for (color in 0..1) {
                val gp = slots[color] ?: continue
                val level = server.getLevel(gp.dimension())
                if (level == null) {
                    data.set(uuid, color, null)
                    continue
                }
                if (!level.isLoaded(gp.pos())) continue

                val be = level.getBlockEntity(gp.pos()) as? PortalControllerBlockEntity
                if (be == null || be.gunColor != color) {
                    data.set(uuid, color, null)
                    continue
                }

                if (be.apertureMask == null) {
                    applyOval(be, be.portalPlane.center.subtract(normal(outward(be)).scale(SURFACE_GAP)))
                    be.markChanged()
                }

                if (stillFits(level, be) == false) {
                    val center = be.portalPlane.center
                    refused("the wall behind the portal at $center changed")
                    unlinkPartner(server, be)
                    level.setBlock(be.blockPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
                    data.set(uuid, color, null)
                    fizzle(level, center)
                }
            }
        }
    }

    private fun fizzle(level: ServerLevel, at: Vec3) {
        level.playSound(null, at.x, at.y, at.z, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.4f, 1.6f)
        level.sendParticles(ParticleTypes.SMOKE, at.x, at.y, at.z, 8, 0.15, 0.15, 0.15, 0.01)
    }
}