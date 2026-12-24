package dev.dominiklol.brokenportals.impl.client.interact

import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.compat.sable.StraddlePick
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.interact.PortalInteract
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.*
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import kotlin.math.sqrt

object PortalPick {
    private const val MAX_INDEX_QUERY_REACH = 64.0
    private const val PICK_EPSILON = 1e-3
    private val sable: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    @JvmStatic fun sableLoaded() = sable

    @JvmRecord
    data class Target(
        val a: PortalControllerBlockEntity,
        val b: PortalControllerBlockEntity,
        val world: ClientDimensions.World?,
        val transform: PortalTransform,
        val inner: HitResult
    ) {
        val level: ClientLevel get() = world?.level ?: (a.level as ClientLevel)
    }

    @JvmStatic
    var target: Target? = null
        private set

    @JvmStatic
    fun update(partial: Float) {
        target = null
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val level = mc.level ?: return
        if (player.isSpectator || ClientDimensions.isSwapped) return

        val blockReach = player.blockInteractionRange()
        val entityReach = player.entityInteractionRange()
        val reach = maxOf(blockReach, entityReach)
        val eye = player.getEyePosition(partial)

        val candidates = if (reach <= MAX_INDEX_QUERY_REACH) {
            ClientPortalRegistry.near(level, eye, reach + PortalControllerBlockEntity.MAX_PLANE_OFFSET + PICK_EPSILON)
        } else {
            ClientPortalRegistry.snapshot(level)
        }

        if (candidates.isEmpty()) return

        val currentEye = player.eyePosition
        val dir = player.getViewVector(partial)
        val end = eye.add(dir.scale(reach))

        val vanillaDist = if (sable) {
            StraddlePick.worldDistance(level, eye, mc.hitResult) ?: reach
        } else {
            val hit = mc.hitResult
            if (hit == null || hit.type == HitResult.Type.MISS) reach else hit.location.distanceTo(eye)
        }

        val maxDist = vanillaDist + PICK_EPSILON
        var bestDistSqr = maxDist * maxDist
        var best: PortalControllerBlockEntity? = null
        var bestPoint: Vec3? = null

        for (a in candidates) {
            if (!PortalInteract.acceptsEntry(a, eye) || !a.acceptsFrom(currentEye)) continue
            val plane = a.portalPlane
            val d0 = plane.signedDistance(eye)
            val d1 = plane.signedDistance(end)
            if (d0 * d1 >= 0.0) continue
            val point = eye.lerp(end, d0 / (d0 - d1))
            if (!plane.containsLaterally(point)) continue
            val distSqr = point.distanceToSqr(eye)
            if (distSqr < bestDistSqr) {
                bestDistSqr = distSqr
                best = a
                bestPoint = point
            }
        }

        val a = best ?: return
        val point = bestPoint ?: return

        val [b, world] = partner(level, a) ?: return
        val transform = a.transformTo(b) ?: return
        val destLevel = world?.level ?: level

        val start = transform.point(point)
        val d = transform.vector(dir).normalize()
        val exitOffset = 0.02
        val from = start.add(d.scale(exitOffset))

        val bestDist = sqrt(bestDistSqr)
        val blockLeft = blockReach - bestDist - exitOffset
        val entityLeft = entityReach - bestDist - exitOffset
        var inner: HitResult = BlockHitResult.miss(from, Direction.getNearest(d.x, d.y, d.z), BlockPos.containing(from))
        var innerDist = Double.MAX_VALUE

        if (blockLeft > 0.0) {
            val hit = destLevel.clip(ClipContext(from, from.add(d.scale(blockLeft)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
            if (hit.type != HitResult.Type.MISS) { inner = hit; innerDist = hit.location.distanceTo(from) }
        }
        if (entityLeft > 0.0) {
            val to = from.add(d.scale(entityLeft))
            val box = AABB(from, to).inflate(1.0)
            for (e in destLevel.getEntities(player, box) { !it.isSpectator && it.isPickable }) {
                val hit = e.boundingBox.inflate(e.pickRadius.toDouble()).clip(from, to).orElse(null) ?: continue
                val dist = hit.distanceTo(from)
                if (dist < innerDist) { inner = EntityHitResult(e, hit); innerDist = dist }
            }
        }

        target = Target(a, b, world, transform, inner)
        mc.hitResult = BlockHitResult.miss(point, Direction.getNearest(dir.x, dir.y, dir.z), BlockPos.containing(point))
        mc.crosshairPickEntity = null
    }

    private fun partner(level: Level, a: PortalControllerBlockEntity): Pair<PortalControllerBlockEntity, ClientDimensions.World?>? {
        val b = PortalRouteClient.partner(a) ?: return null
        val dim = b.level?.dimension() ?: return null
        if (dim == level.dimension()) return b to null
        val world = ClientDimensions.worldFor(dim) ?: return null
        return b to world
    }
}
