package dev.dominiklol.brokenportals.api

import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3


data class PortalPlane(val box: AABB, val axis: Direction.Axis) {
    val center: Vec3 = box.center

    val normal: Vec3 = Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE).let {
        Vec3(it.stepX.toDouble(), it.stepY.toDouble(), it.stepZ.toDouble())
    }

    fun signedDistance(p: Vec3): Double = p.get(axis) - center.get(axis)

    val hasArea: Boolean = Direction.Axis.entries.all { it == axis || box.max(it) > box.min(it) }

    fun containsLaterally(p: Vec3, margin: Double = 0.0): Boolean = hasArea && Direction.Axis.entries.all { a ->
        a == axis || (p.get(a) >= box.min(a) - margin && p.get(a) <= box.max(a) + margin)
    }

    fun crossingFraction(from: Vec3, to: Vec3): Double? {
        val da = signedDistance(from)
        val db = signedDistance(to)
        if ((da >= 0.0) == (db >= 0.0)) return null
        val fraction = da / (da - db)
        return fraction.takeIf { containsLaterally(from.lerp(to, it)) }
    }

    fun crosses(from: Vec3, to: Vec3): Boolean = crossingFraction(from, to) != null

    fun entryFace(after: Vec3): Direction =
        Direction.fromAxisAndDirection(
            axis,
            if (signedDistance(after) >= 0.0) Direction.AxisDirection.NEGATIVE else Direction.AxisDirection.POSITIVE
        )

    val corners: List<Vec3> by lazy {
        val c = center.get(axis)
        fun point(u: Double, v: Double): Vec3 = when (axis) {
            Direction.Axis.X -> Vec3(c, u, v)
            Direction.Axis.Y -> Vec3(u, c, v)
            Direction.Axis.Z -> Vec3(u, v, c)
        }
        val [ua, va] = when (axis) {
            Direction.Axis.X -> Direction.Axis.Y to Direction.Axis.Z
            Direction.Axis.Y -> Direction.Axis.X to Direction.Axis.Z
            Direction.Axis.Z -> Direction.Axis.X to Direction.Axis.Y
        }
        listOf(
            point(box.min(ua), box.min(va)),
            point(box.max(ua), box.min(va)),
            point(box.max(ua), box.max(va)),
            point(box.min(ua), box.max(va))
        )
    }

    val quadBox: AABB by lazy {
        val c = center.get(axis)
        when (axis) {
            Direction.Axis.X -> AABB(c - 0.01, box.minY, box.minZ, c + 0.01, box.maxY, box.maxZ)
            Direction.Axis.Y -> AABB(box.minX, c - 0.01, box.minZ, box.maxX, c + 0.01, box.maxZ)
            Direction.Axis.Z -> AABB(box.minX, box.minY, c - 0.01, box.maxX, box.maxY, c + 0.01)
        }
    }
}
