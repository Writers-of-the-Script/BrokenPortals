package dev.dominiklol.brokenportals.impl.gun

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
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import net.thebrokenscript.brokencore.api.dsl.clipRangeless
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.api.PortalShape
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.compat.simulated.PortalSubLevelGuard
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlock
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.item.PortalGunItem
import dev.dominiklol.brokenportals.impl.registry.BPBlocks
import software.bernie.geckolib.animatable.GeoItem
import java.util.*

@ForceRuntimeInit
object PortalGun {
    const val BLACK = 0
    const val RED = 1

    const val COOLDOWN_TICKS = 6
    private const val MIN_SERVER_INTERVAL = 3L

    private const val SURFACE_GAP = 0.002

    private const val WALL_THICKNESS = 6.0

    private const val WIDTH = 1.4
    private const val HEIGHT = 2.0
    private const val VALIDATE_TICKS = 10

    private val lastFire = HashMap<UUID, Long>()

    init {
        PlatformUtil.onServerTickEnd { server ->
            if (server.tickCount % VALIDATE_TICKS == 0) validateAll(server)
        }
    }

    @JvmStatic
    fun outward(be: PortalControllerBlockEntity): Direction =
        if (be.gunColor == BLACK) be.orientation.front else be.orientation.front.opposite

    @JvmStatic
    fun cells(be: PortalControllerBlockEntity): List<BlockPos> =
        listOf(be.blockPos, be.blockPos.relative(be.orientation.top))

    @JvmStatic
    fun sides(be: PortalControllerBlockEntity): List<BlockPos> =
        sideCells(cells(be), lateral(outward(be), be.orientation.top))

    private fun lateral(n: Direction, top: Direction): Direction {
        val axis = Direction.Axis.entries.first { it != n.axis && it != top.axis }
        return Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE)
    }

    private fun sideCells(core: List<BlockPos>, lateral: Direction): List<BlockPos> =
        core.flatMap { listOf(it.relative(lateral), it.relative(lateral.opposite)) }

    fun fire(player: ServerPlayer, color: Int) {
        if (color != BLACK && color != RED) return
        if (player.mainHandItem.item !is PortalGunItem || player.isSpectator) return

        val gun = player.mainHandItem.item as PortalGunItem

        val level = player.serverLevel()
        val now = level.gameTime
        if (now - (lastFire[player.uuid] ?: (Long.MIN_VALUE / 2)) < MIN_SERVER_INTERVAL) return
        lastFire[player.uuid] = now

        val server = level.server
        val data = PortalGunData.get(server)

        //val inst = GeoItem.getOrAssignId(player.mainHandItem, level)

        //gun.triggerAnim<PortalGunItem>(player, inst, "main_controller", "fire")

        level.playSound(
            null, player.x, player.eyeY, player.z, SoundEvents.ENDER_EYE_LAUNCH, SoundSource.PLAYERS,
            0.6f, if (color == BLACK) 1.5f else 1.15f
        )

        val eye = player.eyePosition
        val hit = level.clipRangeless(eye, player.lookAngle, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())
        if (hit.type != HitResult.Type.BLOCK) return

        val old = data.get(player.uuid, color)
        val other = data.get(player.uuid, 1 - color)

        val ignore = old?.takeIf { it.dimension() == level.dimension() }?.pos()
        val otherBe = other?.takeIf { it.dimension() == level.dimension() }?.let { gp ->
            (level.getBlockEntity(gp.pos()) as? PortalControllerBlockEntity)?.takeIf { it.gunColor == 1 - color }
        }
        val otherCore = otherBe?.let { cells(it).toSet() } ?: emptySet()
        val otherFootprint = otherBe?.let { (cells(it) + sides(it)).toSet() } ?: emptySet()

        val placement = placementFor(level, player, hit, color, ignore, otherCore, otherFootprint)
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
        be.shape = PortalShape(
            width = WIDTH,
            height = HEIGHT,
            offsetUp = 0.5,
            offsetFront = (if (color == BLACK) -1.0 else 1.0) * (0.5 - SURFACE_GAP),
            thickness = WALL_THICKNESS,
        )
        be.markChanged()
        data.set(player.uuid, color, GlobalPos.of(level.dimension(), placement.base))

        other?.let { find(server, it, 1 - color) }?.let { link(be, it) }

        level.playSound(
            null, placement.base, SoundEvents.ENDERMAN_TELEPORT, SoundSource.BLOCKS,
            0.4f, if (color == BLACK) 1.7f else 1.35f
        )
    }

    private class Placement(val base: BlockPos, val front: Direction, val top: Direction)

    private fun placementFor(
        level: ServerLevel, player: ServerPlayer, hit: BlockHitResult, color: Int, ignore: BlockPos?,
        otherCore: Set<BlockPos>, otherFootprint: Set<BlockPos>
    ): Placement? {
        val n = hit.direction
        val top = if (n.axis.isHorizontal) Direction.UP else player.direction
        val c0 = hit.blockPos.relative(n)

        var frac = hit.location.subtract(Vec3.atLowerCornerOf(hit.blockPos)).get(top.axis)
        if (top.axisDirection == Direction.AxisDirection.NEGATIVE) frac = 1.0 - frac
        val lower = c0.relative(top.opposite)
        val candidates = if (frac >= 0.5) listOf(c0, lower) else listOf(lower, c0)

        val lateral = lateral(n, top)
        for (base in candidates) {
            val cells = listOf(base, base.relative(top))
            val sides = sideCells(cells, lateral)
            if (cells.any { it in otherFootprint } || sides.any { it in otherCore }) continue
            if (cells.all { fits(level, it, n, ignore) } && sides.all { sideFits(level, it, n) }) {
                return Placement(base, if (color == BLACK) n else n.opposite, top)
            }
        }
        return null
    }

    private fun sideFits(level: ServerLevel, cell: BlockPos, n: Direction): Boolean {
        val state = level.getBlockState(cell)
        if (!state.getCollisionShape(level, cell).isEmpty || !state.fluidState.isEmpty) return false
        val wall = cell.relative(n.opposite)
        return level.getBlockState(wall).isFaceSturdy(level, wall, n)
    }

    private fun fits(level: ServerLevel, cell: BlockPos, n: Direction, ignore: BlockPos?): Boolean {
        if (cell != ignore) {
            val state = level.getBlockState(cell)
            if (!state.canBeReplaced() || !state.fluidState.isEmpty) return false
            if (!state.getCollisionShape(level, cell).isEmpty || level.getBlockEntity(cell) != null) return false
        }
        val wall = cell.relative(n.opposite)
        return level.getBlockState(wall).isFaceSturdy(level, wall, n)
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
        for ((uuid, slots) in data.portals.entries.toList()) {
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

                val n = outward(be)
                if (!cells(be).all { fits(level, it, n, ignore = be.blockPos) } || !sides(be).all { sideFits(level, it, n) }) {
                    unlinkPartner(server, be)
                    level.setBlock(be.blockPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
                    data.set(uuid, color, null)
                    fizzle(level, Vec3.atCenterOf(be.blockPos))
                }
            }
        }
    }

    private fun fizzle(level: ServerLevel, at: Vec3) {
        level.playSound(null, at.x, at.y, at.z, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.4f, 1.6f)
        level.sendParticles(ParticleTypes.SMOKE, at.x, at.y, at.z, 8, 0.15, 0.15, 0.15, 0.01)
    }
}
