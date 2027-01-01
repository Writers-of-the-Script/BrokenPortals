package dev.dominiklol.brokenportals.impl.builder

import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalRotation
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.floor

internal object PortalBuilderGrab {
    const val REACH = 32.0
    const val MIN_GRAB_DISTANCE = 0.25
    private const val SURFACE_EPS = 0.025

    enum class Snap(val step: Double, val label: String) {
        OFF(0.0, "Off"),
        SIXTEENTH(1.0 / 16, "1/16"),
        EIGHTH(1.0 / 8, "1/8"),
        QUARTER(0.25, "1/4"),
        HALF(0.5, "1/2"),
        BLOCK(1.0, "1 block");

        fun cycle(steps: Int): Snap = entries[Math.floorMod(ordinal + steps, entries.size)]
    }

    fun scrollDistance(distance: Double, scroll: Double, fine: Boolean): Double =
        (distance + scroll * if (fine) 0.0625 else 0.5)
            .coerceIn(MIN_GRAB_DISTANCE, REACH)

    data class Grip(val distance: Double, val offset: Vec3)

    data class Pick(val portal: PortalControllerBlockEntity, val grip: Grip)

    data class Placement(val shift: Vec3, val plane: PortalPlane) {
        fun withinLimits(level: Level): Boolean {
            val pos = BlockPos.containing(plane.center)
            return shift == PortalControllerBlockEntity.clampShift(shift) &&
                level.isInWorldBounds(pos) && level.isLoaded(pos)
        }
    }

    fun canMove(portal: PortalControllerBlockEntity): Boolean =
        !portal.isRemoved && !portal.isInfinite && !portal.isGunPortal &&
            !portal.animating && portal.contributions.isEmpty()

    fun pick(player: Player, portals: Iterable<PortalControllerBlockEntity>): Pick? {
        val level = player.level()
        val eye = player.eyePosition
        val look = player.lookAngle

        val hit = level.clip(ClipContext(eye, eye.add(look.scale(REACH)),
            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))

        val hitPoint = if (hit.type != HitResult.Type.BLOCK) null

        else PortalBuilderSpace.at(level, hit.blockPos)?.worldPoint(hit.location)

        val blockDistance = hitPoint?.let { eye.distanceTo(it) } ?: REACH
        var bestDistance = minOf(REACH, blockDistance + SURFACE_EPS)
        var best: Pick? = null

        for (portal in portals) {
            if (portal.isRemoved || portal.level !== level || portal.isInfinite) continue
            val plane = portal.portalPlane
            val distance = intersection(plane, eye, look, bestDistance) ?: continue
            bestDistance = distance
            val point = eye.add(look.scale(distance))
            best = Pick(portal, Grip(distance, portal.localVector(point.subtract(plane.center))))
        }
        if (best != null) return best

        // The controller itself is also a handle, including for a closed aperture.
        if (hitPoint == null || !level.isLoaded(hit.blockPos)) return null
        val portal = level.getBlockEntity(hit.blockPos) as? PortalControllerBlockEntity ?: return null
        return Pick(portal, Grip(blockDistance, portal.localVector(hitPoint.subtract(portal.portalPlane.center))))
    }

    internal fun intersection(plane: PortalPlane, eye: Vec3, look: Vec3, reach: Double): Double? {
        val speed = look.dot(plane.normal)
        if (abs(speed) < 1e-8) return null
        val distance = -plane.signedDistance(eye) / speed
        if (distance !in 0.0..reach) return null
        return distance.takeIf { plane.containsLaterally(eye.add(look.scale(it))) }
    }

    fun placement(
        portal: PortalControllerBlockEntity, grip: Grip, eye: Vec3, look: Vec3, snap: Snap = Snap.OFF,
    ): Placement {
        val plane = portal.portalPlane
        val target = eye.add(look.scale(grip.distance)).subtract(portal.worldVector(grip.offset))
        val delta = snapped(portal, target.subtract(plane.center), snap)
        val local = portal.orientation.matrix.transpose().transform(portal.localVector(delta))
        return Placement(portal.shift.add(local), plane.copy(box = plane.box.move(delta)))
    }

    private fun snapped(portal: PortalControllerBlockEntity, delta: Vec3, snap: Snap): Vec3 {
        val plane = portal.portalPlane
        val level = portal.level
        if (snap == Snap.OFF || !portal.mounted || level == null) return snapDelta(plane, delta, snap)
        val space = PortalBuilderSpace.at(level, portal.blockPos) ?: return delta
        val center = space.point(plane.center)
        val turned = portal.rotateAperture && portal.obbRotation != PortalRotation()
        val local = PortalPlane(plane.box.move(center.subtract(plane.center)), plane.axis, plane.frame.takeIf { turned })
        return portal.worldVector(snapDelta(local, portal.localVector(delta), snap))
    }

    internal fun snapDelta(plane: PortalPlane, delta: Vec3, snap: Snap): Vec3 {
        if (snap == Snap.OFF) return delta
        fun correction(axis: Direction.Axis): Double {
            val anchor = if (plane.oriented || axis == plane.axis) plane.center.get(axis) else plane.box.min(axis)
            val target = anchor + delta.get(axis)
            return floor(target / snap.step + 0.5) * snap.step - target
        }
        return delta.add(Vec3(correction(Direction.Axis.X), correction(Direction.Axis.Y), correction(Direction.Axis.Z)))
    }
}
