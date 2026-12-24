package dev.dominiklol.brokenportals.impl.viewing

import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelStraddle
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.util.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@ForceRuntimeInit
object PortalViewingServer {
    private const val MAX_ENTRIES = 256

    private const val BLOCKED_CACHE_TICKS = 10L

    private const val PRUNE_SIZE = 1024

    private class Entry(val level: ServerLevel) {
        val until = Long2LongOpenHashMap()

        val blockedUntil = Long2LongOpenHashMap()

        fun prune(now: Long) {
            if (until.size > PRUNE_SIZE) until.long2LongEntrySet().removeIf { it.longValue < now }
            if (blockedUntil.size > PRUNE_SIZE) blockedUntil.long2LongEntrySet().removeIf { it.longValue < now }
        }
    }

    private val players = HashMap<UUID, Entry>()

    init {
        PlatformUtil.onPlayerLoggedOut { players.remove(it.uuid) }
    }

    private fun entryFor(player: ServerPlayer, level: ServerLevel): Entry {
        val e = players[player.uuid]
        if (e != null && e.level === level) return e
        return Entry(level).also { players[player.uuid] = it }
    }

    fun report(player: ServerPlayer, portals: List<Long>) {
        val level = player.serverLevel()
        val e = entryFor(player, level)
        val now = level.gameTime
        val until = now + PortalViewingRules.EXPIRE_TICKS

        e.until.long2LongEntrySet().removeIf { it.longValue < now }
        e.blockedUntil.long2LongEntrySet().removeIf { it.longValue < now }
        for (p in portals.take(MAX_ENTRIES)) e.until.put(p, until)
    }

    @JvmStatic
    fun isViewing(player: ServerPlayer, be: PortalControllerBlockEntity): Boolean {
        val level = player.serverLevel()
        if (be.level !== level || be.isRemoved || !be.shouldRender) return false

        val route = PortalRoutes.destination(level.server, be, player) ?: return false
        if (route.dimension() != level.dimension() && SubLevelStraddle.carriesThrough(player, be.blockPos.asLong())) return true

        val eye = player.eyePosition
        val box = be.worldAabb
        val d2 = box.distanceToSqr(eye)
        if (d2 > PortalViewingRules.MAX_DISTANCE * PortalViewingRules.MAX_DISTANCE) return false
        if (!be.acceptsFrom(eye)) return false
        if (d2 < PortalViewingRules.NEAR * PortalViewingRules.NEAR) return true

        val now = level.gameTime
        val key = be.blockPos.asLong()
        val e = entryFor(player, level)
        if (e.until.get(key) >= now) return true
        if (e.blockedUntil.get(key) >= now) return false

        val look = player.lookAngle
        val plane = be.portalPlane
        if (!isLookingAt(be, eye, look, plane)) return false

        if (player.isSpectator) return true

        val reaches = anyRayReaches(level, eye, look, plane, box)
        if (reaches) e.until.put(key, now + PortalViewingRules.EXPIRE_TICKS)
        else e.blockedUntil.put(key, now + BLOCKED_CACHE_TICKS)
        e.prune(now)
        return reaches
    }

    private fun isLookingAt(be: PortalControllerBlockEntity, eye: Vec3, look: Vec3, plane: PortalPlane): Boolean {
        val nLook = look.normalize()
        val w = plane.center.get(plane.axis)
        val denom = nLook.get(plane.axis)

        if (abs(denom) > 1.0e-6) {
            val t = (w - eye.get(plane.axis)) / denom
            if (t > 0.0) {
                val hit = eye.add(nLook.scale(t))
                val maxD = PortalViewingRules.MAX_DISTANCE
                if (hit.distanceToSqr(eye) <= maxD * maxD) {
                    if (be.isInfinite || plane.containsLaterally(hit, margin = 0.5)) {
                        return true
                    }
                }
            }
        }

        val (ua, va) = when (plane.axis) {
            Direction.Axis.X -> Direction.Axis.Y to Direction.Axis.Z
            Direction.Axis.Y -> Direction.Axis.X to Direction.Axis.Z
            Direction.Axis.Z -> Direction.Axis.X to Direction.Axis.Y
        }
        val b = plane.box

        val span = PortalViewingRules.SAMPLE_SPAN
        val uMin = if (be.isInfinite) max(b.min(ua), eye.get(ua) - span) else b.min(ua)
        val uMax = if (be.isInfinite) min(b.max(ua), eye.get(ua) + span) else b.max(ua)
        val vMin = if (be.isInfinite) max(b.min(va), eye.get(va) - span) else b.min(va)
        val vMax = if (be.isInfinite) min(b.max(va), eye.get(va) + span) else b.max(va)

        val relU = (eye.get(ua) + nLook.get(ua) * 8.0).coerceIn(uMin, uMax)
        val relV = (eye.get(va) + nLook.get(va) * 8.0).coerceIn(vMin, vMax)
        val target = PortalViewingRules.point(plane.axis, w, ua, relU, va, relV)

        val toTarget = target.subtract(eye)
        val lenSqr = toTarget.lengthSqr()
        if (lenSqr < 1.0e-6) return true
        val dir = toTarget.scale(1.0 / sqrt(lenSqr))
        return nLook.dot(dir) >= PortalViewingRules.MIN_LOOK_DOT
    }

    private fun anyRayReaches(level: ServerLevel, eye: Vec3, look: Vec3, plane: PortalPlane, ignore: AABB): Boolean =
        PortalViewingRules.rayTargets(eye, look.normalize(), plane).any { !blocked(level, eye, it, ignore) }

    private fun blocked(level: ServerLevel, from: Vec3, to: Vec3, ignore: AABB): Boolean {
        val start = BlockPos.containing(from)
        return BlockGetter.traverseBlocks<Boolean?, Unit>(from, to, Unit, { _, pos ->
            if (pos == start || ignore.contains(pos.center)) null
            else if (level.getBlockState(pos).isSolidRender(level, pos)) true
            else null
        }, { false }) ?: false
    }
}