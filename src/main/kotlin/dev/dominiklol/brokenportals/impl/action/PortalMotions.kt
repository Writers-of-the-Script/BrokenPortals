package dev.dominiklol.brokenportals.impl.action

import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalCrossings
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import java.util.*
import kotlin.math.abs

object PortalMotions {
    private const val SWEEP_HISTORY_TICKS = 4L

    private data class ServerSweep(val tick: Long, val plane: PortalPlane, val movement: Vec3, val discontinuity: Int)

    private val serverSweeps = WeakHashMap<PortalControllerBlockEntity, java.util.ArrayDeque<ServerSweep>>()

    @JvmRecord
    data class Spec(
        val roll: Float?,
        val right: Double?,
        val up: Double?,
        val front: Double?,
        val relative: Boolean,
        val durationTicks: Int,
        val easeType: Int,
        val easeMode: Int,
    )

    @JvmRecord
    data class PausedLoop(val tick: Int, val configKey: Int?)

    class Contribution(var roll: Double = 0.0, var shift: Vec3 = Vec3.ZERO, var pausedLoop: PausedLoop? = null)

    private fun refresh(be: PortalControllerBlockEntity, time: Double) {
        var roll = be.baseRoll
        var shift = be.baseShift
        for (m in be.layers) {
            if (m.wrappedSinceLastSample(time)) be.motionDiscontinuity++
            roll += m.rollAt(time)
            shift = shift.add(m.shiftAt(time))
        }
        be.roll = roll.toFloat()
        be.shift = PortalControllerBlockEntity.clampShift(shift)
    }

    private fun beginSession(be: PortalControllerBlockEntity) {
        if (be.layers.isNotEmpty()) return
        be.baseRoll = be.roll.toDouble()
        be.baseShift = be.shift
    }

    private fun bake(be: PortalControllerBlockEntity, m: PortalMotion, time: Double) {
        val roll = m.rollAt(time)
        val before = be.baseShift
        be.baseRoll += roll
        be.baseShift = PortalControllerBlockEntity.clampShift(before.add(m.shiftAt(time)))

        val c = be.contributions.getOrPut(m.owner) { Contribution() }
        c.roll += roll
        c.shift = c.shift.add(be.baseShift.subtract(before))
    }

    private fun take(be: PortalControllerBlockEntity, owner: Long): PortalMotion? {
        val i = be.layers.indexOfFirst { it.owner == owner }
        return if (i < 0) null else be.layers.removeAt(i)
    }

    private fun changed(be: PortalControllerBlockEntity, wasAnimating: Boolean) {
        be.markChanged()
        if (be.layers.isNotEmpty()) track(be)
        if (wasAnimating != be.layers.isNotEmpty()) PortalCrossings.invalidate()
    }

    @JvmStatic
    fun start(be: PortalControllerBlockEntity, owner: Long, spec: Spec) {
        val level = be.level as? ServerLevel ?: return
        val time = level.gameTime.toDouble()
        val wasAnimating = be.layers.isNotEmpty()
        beginSession(be)
        take(be, owner)?.let { bake(be, it, time) }
        be.contributions[owner]?.pausedLoop = null
        refresh(be, time)

        val curRoll = be.roll.toDouble()
        val cur = be.shift

        val dRoll = when {
            spec.roll == null -> 0.0
            spec.relative -> spec.roll.toDouble()
            else -> spec.roll.toDouble() - curRoll
        }
        val dShift = if (spec.relative) {
            Vec3(spec.right ?: 0.0, spec.up ?: 0.0, spec.front ?: 0.0)
        } else {
            val target = PortalControllerBlockEntity.clampShift(
                Vec3(spec.right ?: cur.x, spec.up ?: cur.y, spec.front ?: cur.z)
            )
            target.subtract(cur)
        }

        if (abs(dRoll) < 1e-4 && dShift.lengthSqr() < 1e-10) {
            changed(be, wasAnimating)
            return
        }

        val m = PortalMotion(owner, false, dRoll, dShift, level.gameTime, spec.durationTicks, spec.easeType, spec.easeMode)
        if (spec.durationTicks <= 0) bake(be, m, time) else be.layers += m
        refresh(be, time)
        changed(be, wasAnimating)
    }

    @JvmStatic
    fun startContinuous(
        be: PortalControllerBlockEntity,
        owner: Long,
        rollPerSecond: Float?,
        rightPerSecond: Double?,
        upPerSecond: Double?,
        frontPerSecond: Double?,
    ) {
        val level = be.level as? ServerLevel ?: return
        val time = level.gameTime.toDouble()
        val wasAnimating = be.layers.isNotEmpty()
        beginSession(be)
        take(be, owner)?.let { bake(be, it, time) }
        be.contributions[owner]?.pausedLoop = null
        be.layers += PortalMotion(
            owner, true,
            (rollPerSecond ?: 0f).toDouble(),
            Vec3(rightPerSecond ?: 0.0, upPerSecond ?: 0.0, frontPerSecond ?: 0.0),
            level.gameTime, 0, 0, 0,
        )
        refresh(be, time)
        changed(be, wasAnimating)
    }

    internal fun startLoop(be: PortalControllerBlockEntity, owner: Long, end: Spec, start: ActionLoop) {
        val level = be.level as? ServerLevel ?: return
        val time = level.gameTime.toDouble()
        val wasAnimating = be.layers.isNotEmpty()
        beginSession(be)
        take(be, owner)?.let { bake(be, it, time) }
        refresh(be, time)

        val previous = be.contributions[owner]
        val configKey = 31 * end.hashCode() + start.hashCode()
        val phase = previous?.pausedLoop
            ?.takeIf { it.configKey == null || it.configKey == configKey }
            ?.tick?.takeIf { it in 0 until end.durationTicks } ?: 0
        previous?.pausedLoop = null

        val current = be.shift
        val anchor = if (end.relative) current.subtract(previous?.shift ?: Vec3.ZERO) else Vec3.ZERO
        val currentRoll = be.roll.toDouble()
        val rollAnchor = if (end.relative) currentRoll - (previous?.roll ?: 0.0) else 0.0

        fun shiftTarget(right: Double?, up: Double?, front: Double?) = Vec3(
            right?.let { anchor.x + it } ?: current.x,
            up?.let { anchor.y + it } ?: current.y,
            front?.let { anchor.z + it } ?: current.z,
        )

        val initial = shiftTarget(start.right.takeIf { end.right != null }, start.up.takeIf { end.up != null },
            start.front.takeIf { end.front != null })
        val destination = shiftTarget(end.right, end.up, end.front)
        val initialRoll = if (end.roll != null) rollAnchor + start.roll else currentRoll
        val finalRoll = end.roll?.let { rollAnchor + it } ?: currentRoll

        be.layers += PortalMotion(
            owner, true, finalRoll - initialRoll, destination.subtract(initial), level.gameTime - phase, end.durationTicks,
            end.easeType, end.easeMode, PortalMotion.LoopStart(initialRoll - currentRoll, initial.subtract(current), configKey),
        )

        be.motionDiscontinuity++

        refresh(be, time)
        changed(be, wasAnimating)
    }

    @JvmStatic
    fun stop(be: PortalControllerBlockEntity, owner: Long): Boolean {
        val level = be.level as? ServerLevel ?: return false
        val time = level.gameTime.toDouble()
        val wasAnimating = be.layers.isNotEmpty()
        val m = take(be, owner) ?: return false
        bake(be, m, time)
        be.contributions[owner]?.pausedLoop = m.loop?.let { PausedLoop(m.loopTick(level.gameTime), it.configKey) }
        refresh(be, time)
        changed(be, wasAnimating)
        return true
    }

    internal fun restore(be: PortalControllerBlockEntity, owner: Long, ticks: Int, ease: Int, mode: Int) {
        if (ticks == 0) {
            reset(be, owner)
            return
        }
        stop(be, owner)
        val contribution = be.contributions[owner] ?: return
        val delta = contribution.shift.scale(-1.0)
        start(be, owner, Spec(-contribution.roll.toFloat(), delta.x, delta.y, delta.z, true, ticks, ease, mode))
    }

    @JvmStatic
    fun reset(be: PortalControllerBlockEntity, owner: Long): Boolean {
        val level = be.level as? ServerLevel ?: return false
        val time = level.gameTime.toDouble()
        val wasAnimating = be.layers.isNotEmpty()
        beginSession(be)
        val running = take(be, owner)
        val c = be.contributions.remove(owner)
        if (running == null && c == null) return false
        if (c != null) {
            be.baseRoll -= c.roll
            be.baseShift = PortalControllerBlockEntity.clampShift(be.baseShift.subtract(c.shift))
        }
        refresh(be, time)
        changed(be, wasAnimating)
        return true
    }

    @JvmStatic
    fun hasContribution(be: PortalControllerBlockEntity, owner: Long): Boolean =
        be.contributions.containsKey(owner) || be.layers.any { it.owner == owner }

    @JvmStatic
    fun serverTick(be: PortalControllerBlockEntity, level: ServerLevel) {
        if (be.layers.isEmpty()) return

        val time = level.gameTime.toDouble()
        val before = be.portalPlane

        val discontinuity = be.motionDiscontinuity
        var finished = false
        val it = be.layers.iterator()

        while (it.hasNext()) {
            val m = it.next()
            if (m.done(time)) {
                it.remove()
                bake(be, m, time)
                m.completed = true
                finished = true
            }
        }
        refresh(be, time)

        if (be.motionDiscontinuity == discontinuity) {
            val after = be.portalPlane
            if (before.axis == after.axis && after.signedDistance(before.center) != 0.0) {
                val tick = level.gameTime
                val sweeps = serverSweeps.getOrPut(be) { ArrayDeque() }
                while (sweeps.isNotEmpty() && tick - sweeps.getFirst().tick > SWEEP_HISTORY_TICKS) sweeps.removeFirst()
                sweeps.addLast(ServerSweep(tick, after, after.center.subtract(before.center), discontinuity))
            }
        }

        if (finished) {
            be.markChanged()
            if (be.layers.isEmpty()) PortalCrossings.invalidate()
        }
    }

    internal fun recentSweepTravel(be: PortalControllerBlockEntity, level: ServerLevel, eye: Vec3, lastTeleport: Long?): Vec3? {
        val sweeps = serverSweeps[be]?.descendingIterator() ?: return null
        val current = be.portalPlane
        while (sweeps.hasNext()) {
            (val tick, val plane, val movement, val discontinuity) = sweeps.next()

            if (level.gameTime - tick > SWEEP_HISTORY_TICKS || (lastTeleport != null && tick <= lastTeleport)) break

            if (discontinuity != be.motionDiscontinuity || plane.axis != current.axis) break

            val travel = movement.scale(-1.0)

            if (plane.crosses(eye.add(movement), eye) &&
                (current.signedDistance(eye) >= 0.0) == (travel.dot(current.normal) > 0.0)) return travel
        }
        return null
    }

    private class ClientMotion(var center: Vec3, var discontinuity: Int) {
        var movement: Vec3? = null
        var finished = false
        var endShift: Vec3? = null

        fun sample(be: PortalControllerBlockEntity) {
            val nextCenter = be.portalPlane.center
            val nextDiscontinuity = be.motionDiscontinuity
            movement = if (nextDiscontinuity == discontinuity && nextCenter != center) nextCenter.subtract(center) else null
            center = nextCenter
            discontinuity = nextDiscontinuity
        }
    }

    private val animating = WeakHashMap<PortalControllerBlockEntity, ClientMotion>()

    private fun endShift(be: PortalControllerBlockEntity): Vec3? {
        if (be.layers.any { it.continuous }) return null
        var shift = be.baseShift
        for (m in be.layers.sortedBy { it.start + it.duration }) {
            shift = PortalControllerBlockEntity.clampShift(shift.add(m.shiftAt((m.start + m.duration).toDouble())))
        }
        return shift
    }

    @JvmStatic
    fun track(be: PortalControllerBlockEntity) {
        if (be.level?.isClientSide == true && be.animating) {
            val motion = animating.computeIfAbsent(be) { ClientMotion(be.portalPlane.center, be.motionDiscontinuity) }
            motion.finished = false
            motion.endShift = endShift(be)
        }
    }

    internal fun forEachMovingPortal(level: Level, visit: (PortalControllerBlockEntity, Vec3) -> Unit) {
        for ([portal, motion] in animating) {
            val movement = motion.movement ?: continue
            if (portal.level === level && !portal.isRemoved) visit(portal, movement)
        }
    }

    @JvmStatic
    fun clientFrame(partialTick: Float) {
        if (animating.isEmpty()) return
        val it = animating.entries.iterator()

        while (it.hasNext()) {
            val [be, motion] = it.next()
            val level = be.level
            if (motion.finished) {
                it.remove()
                continue
            }
            if (level == null || be.isRemoved) {
                it.remove()
                ClientPortalRegistry.invalidate()
                continue
            }
            if (be.layers.isEmpty()) {
                val end = motion.endShift
                if (end != null && be.shift.distanceToSqr(end) <= 1e-12) motion.sample(be) else motion.movement = null
            } else {
                val time = level.gameTime + partialTick.toDouble()
                val layerCount = be.layers.size
                val layers = be.layers.iterator()

                while (layers.hasNext()) {
                    val m = layers.next()
                    if (m.done(time)) {
                        layers.remove()
                        bake(be, m, time)
                    }
                }

                refresh(be, time)
                motion.sample(be)
                if (be.layers.isNotEmpty() && be.layers.size != layerCount) motion.endShift = endShift(be)
            }
            if (be.layers.isEmpty()) {
                if (motion.movement == null) it.remove() else motion.finished = true
                ClientPortalRegistry.invalidate()
            }
        }
    }
}
