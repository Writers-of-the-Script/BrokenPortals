package dev.dominiklol.brokenportals.impl.phys

import dev.dominiklol.brokenportals.api.PortalTransform
import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import kotlin.math.abs

internal object PortalMovement {
    private const val EPS = 1e-7

    class Space(
        private val box: AABB,
        private val shapes: List<VoxelShape>,
        private val transform: PortalTransform? = null,
    ) {
        private val right = transform?.direction(Direction.EAST) ?: Direction.EAST
        private val up = transform?.direction(Direction.UP) ?: Direction.UP
        private val forward = transform?.direction(Direction.SOUTH) ?: Direction.SOUTH

        fun limit(axis: Direction.Axis, offset: Vec3, distance: Double, sweep: Vec3?): Double {
            val direction = when (axis) {
                Direction.Axis.X -> right
                Direction.Axis.Y -> up
                Direction.Axis.Z -> forward
            }

            val sign = direction.axisDirection.step

            val start = when {
                sweep != null -> box.expandTowards(transform?.vector(sweep) ?: sweep)
                offset == Vec3.ZERO -> box
                else -> box.move(transform?.vector(offset) ?: offset)
            }

            val allowed = Shapes.collide(direction.axis, start, shapes, distance * sign) * sign

            if (allowed == distance) return distance
            if (allowed * distance <= 0.0 || abs(allowed) < EPS) return 0.0

            return if (abs(allowed) < abs(distance)) allowed else distance
        }
    }

    private fun limit(
        spaces: List<Space>, axis: Direction.Axis, offset: Vec3, distance: Double, sweep: Vec3? = null,
    ): Double {
        var remaining = distance

        for (space in spaces) {
            if (remaining == 0.0) break
            remaining = space.limit(axis, offset, remaining, sweep)
        }

        return remaining
    }

    private fun slide(spaces: List<Space>, motion: Vec3, y: Double): Vec3 {
        var x = motion.x
        var z = motion.z

        if (abs(x) < abs(z)) {
            z = limit(spaces, Direction.Axis.Z, Vec3(0.0, y, 0.0), z)
            x = limit(spaces, Direction.Axis.X, Vec3(0.0, y, z), x)
        } else {
            x = limit(spaces, Direction.Axis.X, Vec3(0.0, y, 0.0), x)
            z = limit(spaces, Direction.Axis.Z, Vec3(x, y, 0.0), z)
        }

        return Vec3(x, y, z)
    }

    fun resolve(
        spaces: List<Space>, local: Vec3, attempted: Vec3, grounded: Boolean, stepHeight: Double,
    ): Vec3 {
        val y = limit(spaces, Direction.Axis.Y, Vec3.ZERO, local.y)
        val direct = slide(spaces, local, y)
        if (direct.x == local.x && direct.z == local.z) return direct
        val landed = attempted.y < 0.0 && y > attempted.y
        if ((!grounded && !landed) || stepHeight <= EPS || attempted.y > 0.0) return direct

        val rise = limit(spaces, Direction.Axis.Y, Vec3.ZERO, stepHeight)

        if (rise <= y + EPS) return direct

        var raised = slide(spaces, local, rise)

        if (raised.horizontalDistanceSqr() < local.horizontalDistanceSqr()) {
            val sweep = Vec3(local.x, 0.0, local.z)
            val clearance = limit(spaces, Direction.Axis.Y, Vec3.ZERO, rise, sweep)

            if (clearance > y + EPS && clearance < rise - EPS) {
                val lower = slide(spaces, local, clearance)
                if (lower.horizontalDistanceSqr() > raised.horizontalDistanceSqr()) raised = lower
            }

        }
        if (raised.horizontalDistanceSqr() <= direct.horizontalDistanceSqr()) return direct

        val down = limit(spaces, Direction.Axis.Y, raised, local.y - raised.y)
        val finalY = raised.y + down

        return Vec3(raised.x, if (abs(finalY) < EPS) 0.0 else finalY, raised.z)
    }
}
