package dev.dominiklol.brokenportals.impl.builder

import dev.dominiklol.brokenportals.api.PortalOrientation
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.Vec3i
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Geometry of the simple build mode, without any world access. Points are in the grid of the clicked block. */
internal object PortalBuildMath {
    const val MIN_SIZE = 1.0 / 16.0
    const val MAX_SIZE = 64.0
    const val MAX_HOLE = 16
    private const val MAX_HOLE_DEPTH = 3
    private const val EPS = 1.0e-3

    fun vec(d: Vec3i): Vec3 = Vec3(d.x.toDouble(), d.y.toDouble(), d.z.toDouble())
    fun vec(d: Direction): Vec3 = Vec3(d.stepX.toDouble(), d.stepY.toDouble(), d.stepZ.toDouble())

    fun snap(value: Double, step: Double): Double = if (step <= 0.0) value else floor(value / step + 0.5) * step

    data class Rect(val center: Vec3, val front: Direction, val top: Direction, val width: Double, val height: Double) {
        val orientation get() = PortalOrientation(front, top, false)
        val right: Vec3 get() = vec(orientation.right)
        val up: Vec3 get() = vec(top)
        val normal: Vec3 get() = vec(front)

        fun at(r: Double, u: Double): Vec3 = center.add(right.scale(r)).add(up.scale(u))
        fun corners(): List<Vec3> {
            val r = width / 2
            val u = height / 2
            return listOf(at(-r, -u), at(r, -u), at(r, u), at(-r, u))
        }
    }

    /** The point that a click would use: on the clicked surface, at the nearest grid line of both other axes. */
    fun surfacePoint(hit: Vec3, face: Direction, step: Double): Vec3 {
        fun c(axis: Direction.Axis) = if (axis == face.axis) hit.get(axis) else snap(hit.get(axis), step)
        return Vec3(c(Direction.Axis.X), c(Direction.Axis.Y), c(Direction.Axis.Z))
    }

    fun airPoint(point: Vec3, step: Double) = Vec3(snap(point.x, step), snap(point.y, step), snap(point.z, step))

    /**
     * The direction a portal at [point] faces. [turn] goes through the three possible planes: standing on floors and
     * lying on walls first, because that is what people usually want.
     */
    fun front(face: Direction, horizontal: Direction, turn: Int, eye: Vec3, point: Vec3): Direction {
        fun towards(d: Direction) = if (eye.subtract(point).dot(vec(d)) >= 0.0) d else d.opposite
        val side = side(horizontal)
        return if (face.axis == Direction.Axis.Y) when (Math.floorMod(turn, 3)) {
            0 -> towards(horizontal.opposite)
            1 -> towards(side)
            else -> face
        } else when (Math.floorMod(turn, 3)) {
            0 -> face
            1 -> towards(side(face))
            else -> towards(Direction.UP)
        }
    }

    private fun side(d: Direction) = when (d) {
        Direction.NORTH -> Direction.EAST
        Direction.EAST -> Direction.SOUTH
        Direction.SOUTH -> Direction.WEST
        else -> Direction.NORTH
    }

    fun top(front: Direction, horizontal: Direction): Direction =
        if (front.axis == Direction.Axis.Y) horizontal else Direction.UP

    /** Where the player aims in the plane through [point]. A block in front of that plane, like the floor, stops it. */
    fun aim(eye: Vec3, look: Vec3, point: Vec3, front: Direction, hit: Vec3?): Vec3? {
        val n = vec(front)
        val speed = look.dot(n)
        val t = if (abs(speed) < 1.0e-6) -1.0 else point.subtract(eye).dot(n) / speed
        val onPlane = eye.add(look.scale(t)).takeIf { t > 0.0 && t <= MAX_SIZE }
        if (hit == null || (onPlane != null && eye.distanceTo(hit) >= t)) return onPlane
        return hit.subtract(n.scale(hit.subtract(point).dot(n)))
    }

    data class Stretch(val end: Vec3, val width: Double, val height: Double, val rect: Rect?)

    fun stretch(point: Vec3, target: Vec3, front: Direction, top: Direction, step: Double): Stretch {
        // From the first corner, which is between grid lines on slabs and carpets.
        fun c(axis: Direction.Axis) =
            point.get(axis) + if (axis == front.axis) 0.0 else snap(target.get(axis) - point.get(axis), step)
        val end = Vec3(c(Direction.Axis.X), c(Direction.Axis.Y), c(Direction.Axis.Z))
        val center = point.add(end).scale(0.5)
        val size = end.subtract(point)
        val shape = Rect(center, front, top, 1.0, 1.0)
        val w = abs(size.dot(shape.right))
        val h = abs(size.dot(shape.up))
        val fits = w in MIN_SIZE - EPS..MAX_SIZE + EPS && h in MIN_SIZE - EPS..MAX_SIZE + EPS
        return Stretch(end, w, h, if (fits) shape.copy(width = w, height = h) else null)
    }

    fun ghost(
        point: Vec3, face: Direction, onSurface: Boolean, front: Direction, top: Direction,
        width: Double, height: Double, step: Double, solid: (Vec3) -> Boolean,
    ): Rect {
        val flat = Rect(point, front, top, width, height)
        fun snapped(rect: Rect): Rect {
            val corner = rect.at(-width / 2, -height / 2)
            fun d(axis: Direction.Axis) = if (axis == front.axis) 0.0 else snap(corner.get(axis), step) - corner.get(axis)
            return rect.copy(center = rect.center.add(Vec3(d(Direction.Axis.X), d(Direction.Axis.Y), d(Direction.Axis.Z))))
        }
        if (!onSurface) return snapped(flat)
        if (front.axis != face.axis) {
            val away = vec(face)
            val extent = if (abs(flat.right.dot(away)) > 0.5) width else height
            val sunk = snapped(flat)

            val edge = sunk.center.subtract(away.scale(sunk.center.subtract(point).dot(away)))
            return flat.copy(center = edge.add(away.scale(extent / 2)))
        }
        var rect = snapped(flat)
        if (front.axis != Direction.Axis.Y) {
            for (_ in 0..ceil(height).toInt()) {
                val foot = rect.at(0.0, -height / 2 + 0.01).add(rect.normal.scale(0.01))
                if (!solid(foot)) break
                val bottom = rect.center.y - height / 2
                rect = rect.copy(center = rect.center.add(Vec3(0.0, floor(bottom + EPS) + 1.0 - bottom, 0.0)))
            }
        }
        return rect
    }

    fun anchor(rect: Rect, free: (BlockPos) -> Boolean): BlockPos? {
        val columns = min(ceil(rect.width).toInt() + 1, 17)
        val rows = min(ceil(rect.height).toInt() + 1, 17)
        val r = max(rect.width / 2 - 0.01, 0.0)
        val u = max(rect.height / 2 - 0.01, 0.0)
        val points = ArrayList<Vec3>(columns * rows + rows)
        for (i in 0 until rows) {
            val y = -u + 2 * u * i / (rows - 1)
            points += rect.at(0.0, y)
            for (k in 0 until columns) points += rect.at(-r + 2 * r * k / (columns - 1), y)
        }
        val start = rect.at(0.0, -u)
        points.sortBy { it.distanceTo(start) }
        for (layer in doubleArrayOf(0.01, -0.01, 1.0, -1.0)) {
            val seen = HashSet<BlockPos>()
            for (p in points) {
                val cell = BlockPos.containing(p.add(rect.normal.scale(layer)))
                if (seen.add(cell) && free(cell)) return cell
            }
        }
        return null
    }

    data class Opening(val rect: Rect, val mounted: Boolean)

    fun hole(
        seed: BlockPos, front: Direction, top: Direction, anywhere: Boolean = false, open: (BlockPos) -> Boolean,
    ): Opening? {
        val o = PortalOrientation(front, top, false)
        val m = o.matrix
        fun at(r: Int, u: Int, f: Int) = seed.offset(m.transform(r, u, f))
        if (!open(seed)) return null

        fun reach(r: Int, u: Int): Int? {
            for (i in 1..MAX_HOLE) if (!open(at(r * i, u * i, 0))) return i - 1
            return null
        }
        val left = reach(-1, 0) ?: return null
        val right = reach(1, 0) ?: return null
        val down = reach(0, -1) ?: return null
        val up = reach(0, 1) ?: return null
        if (left + right >= MAX_HOLE || down + up >= MAX_HOLE) return null

        fun inside(f: Int) = (-down..up).all { u -> (-left..right).all { r -> open(at(r, u, f)) } }
        val floor = front.axis != Direction.Axis.Y

        fun openFrame(f: Int): Double {
            var total = 0
            var free = 0

            fun count(r: Int, u: Int) {
                total++
                if (open(at(r, u, f))) free++
            }

            for (u in -down..up) { count(-left - 1, u); count(right + 1, u) }

            for (r in -left..right) {
                count(r, up + 1)
                if (!floor) count(r, -down - 1)
            }

            return free.toDouble() / total
        }

        if (!inside(0) || openFrame(0) > 0.0) return null

        if (floor && (-left..right).any { open(at(it, -down - 1, 0)) }) return null

        fun opening(forward: Double, mounted: Boolean): Opening {
            val center = Vec3.atCenterOf(seed)
                .add(vec(o.right).scale((right - left) / 2.0))
                .add(vec(top).scale((up - down) / 2.0))
                .add(vec(front).scale(forward))

            return Opening(Rect(center, front, top, left + right + 1.0, down + up + 1.0), mounted)
        }

        if (anywhere) {
            val wall = (-down..up).all { u -> (-left..right).none { r -> open(at(r, u, -1)) } }
            return opening(if (wall) -0.5 else 0.0, wall)
        }

        fun end(direction: Int): Int? {
            for (i in 1..MAX_HOLE_DEPTH) {
                if (!inside(i * direction)) return null
                if (openFrame(i * direction) >= 0.5) return i
            }

            return null
        }

        val ahead = end(1) ?: return null
        val behind = end(-1)
        val through = behind != null && ahead + behind - 1 <= MAX_HOLE_DEPTH

        var bottom = false

        if (!through) {
            if (ahead != 1) return null

            for (i in 1..MAX_HOLE) {

                bottom = !inside(-i)

                if (bottom || openFrame(-i) >= 0.5) break

                if (i == MAX_HOLE) return null
            }
        }

        return opening(if (through) (ahead - behind) / 2.0 else 0.5, bottom)
    }

    data class Pose(
        val center: Vec3, val right: Vec3, val up: Vec3, val normal: Vec3,
        val yawAxis: Vec3, val pitchAxis: Vec3, val width: Double, val height: Double,
    ) {
        fun at(r: Double, u: Double, n: Double = 0.0): Vec3 =
            center.add(right.scale(r)).add(up.scale(u)).add(normal.scale(n))

        val ringRadius get() = max(width, height) / 2 + 0.4
        val arrowLength get() = max(0.8, min(width, height) / 2)
    }

    enum class Kind { RESIZE, MOVE, PUSH, YAW, PITCH, ROLL }

    data class Handle(val kind: Kind, val r: Int = 0, val u: Int = 0) {
        fun point(pose: Pose): Vec3 = when (kind) {
            Kind.RESIZE -> pose.at(r * pose.width / 2, u * pose.height / 2)
            Kind.PUSH -> pose.at(0.0, 0.0, pose.arrowLength)
            else -> pose.center
        }

        fun axis(pose: Pose): Vec3 = when (kind) {
            Kind.YAW -> pose.yawAxis
            Kind.PITCH -> pose.pitchAxis
            else -> pose.normal
        }
    }

    val HANDLES: List<Handle> = buildList {
        for (r in -1..1) for (u in -1..1) if (r != 0 || u != 0) add(Handle(Kind.RESIZE, r, u))
        add(Handle(Kind.PUSH))
        add(Handle(Kind.MOVE))
    }
    val RINGS = listOf(Handle(Kind.ROLL), Handle(Kind.YAW), Handle(Kind.PITCH))

    fun ring(center: Vec3, axis: Vec3, radius: Double, steps: Int = 48): List<Vec3> {
        val a = side(axis)
        val b = axis.cross(a)
        return List(steps) {
            val t = 2 * PI * it / steps
            center.add(a.scale(radius * kotlin.math.cos(t))).add(b.scale(radius * kotlin.math.sin(t)))
        }
    }

    private fun side(axis: Vec3): Vec3 {
        val helper = if (abs(axis.y) < 0.9) Vec3(0.0, 1.0, 0.0) else Vec3(1.0, 0.0, 0.0)
        val v = axis.cross(helper)
        return v.scale(1.0 / sqrt(v.dot(v)))
    }

    fun handles(pose: Pose, eye: Vec3): List<Handle> {
        val view = pose.center.subtract(eye)
        val straight = abs(view.dot(pose.normal)) > 0.97 * sqrt(view.dot(view))
        return if (straight) HANDLES.filter { it.kind != Kind.PUSH } else HANDLES
    }

    fun pick(pose: Pose, eye: Vec3, look: Vec3): Handle? {

        fun miss(p: Vec3, size: Double): Double {
            val t = p.subtract(eye).dot(look)
            if (t <= 0.0) return Double.MAX_VALUE
            return eye.add(look.scale(t)).distanceTo(p) / (size * t + 0.03)
        }

        handles(pose, eye).map { it to miss(it.point(pose), 0.025) }.minBy { it.second }.let { (val first, val second) -> if (second <= 1.0) return first }
        return RINGS.map { h -> h to ring(pose.center, h.axis(pose), pose.ringRadius, 96).minOf { miss(it, 0.015) } }
            .minBy { it.second }.takeIf { it.second <= 1.0 }?.first
    }

    data class Edit(
        val right: Double = 0.0, val up: Double = 0.0, val front: Double = 0.0,
        val width: Double, val height: Double,
        val yaw: Double = 0.0, val pitch: Double = 0.0, val roll: Double = 0.0,
    ) {
        val moves get() = right != 0.0 || up != 0.0 || front != 0.0
        val turns get() = yaw != 0.0 || pitch != 0.0 || roll != 0.0
    }

    fun grip(handle: Handle, pose: Pose, eye: Vec3, look: Vec3): Vec3? {
        if (handle.kind == Kind.PUSH) {
            val b = look.dot(pose.normal)
            val d = 1.0 - b * b
            if (d < 1.0e-4) return null
            val w = eye.subtract(pose.center)
            return Vec3((w.dot(pose.normal) - b * w.dot(look)) / d, 0.0, 0.0)
        }

        val axis = handle.axis(pose)
        val speed = look.dot(axis)

        if (abs(speed) < 1.0e-3) return null

        val t = pose.center.subtract(eye).dot(axis) / speed

        if (t <= 0.0 || t > 128.0) return null

        val p = eye.add(look.scale(t)).subtract(pose.center)

        if (handle.kind == Kind.RESIZE || handle.kind == Kind.MOVE) return Vec3(p.dot(pose.right), p.dot(pose.up), 0.0)

        val a = side(axis)
        return Vec3(atan2(p.dot(axis.cross(a)), p.dot(a)), 0.0, 0.0)
    }

    fun drag(
        handle: Handle, pose: Pose, from: Vec3, to: Vec3, origin: Vec3, step: Double, angle: Double, angleStep: Double,
    ): Edit {
        val still = Edit(width = pose.width, height = pose.height)
        fun edge(center: Double, offset: Double, delta: Double) =
            if (delta == 0.0) offset else snap(center + offset + delta, step) - center

        return when (handle.kind) {
            Kind.RESIZE -> {

                fun side(sign: Int, size: Double, center: Double, delta: Double): Pair<Double, Double> {
                    if (sign == 0 || delta == 0.0) return size to 0.0
                    val e = edge(center, sign * size / 2, delta)
                    val next = (sign * e + size / 2).coerceIn(max(step, MIN_SIZE), MAX_SIZE)
                    return next to sign * (next - size) / 2
                }

                val [w, r] = side(handle.r, pose.width, origin.x, to.x - from.x)
                val [h, u] = side(handle.u, pose.height, origin.y, to.y - from.y)

                still.copy(right = r, up = u, width = w, height = h)
            }

            Kind.MOVE -> still.copy(
                right = edge(origin.x, -pose.width / 2, to.x - from.x) + pose.width / 2,
                up = edge(origin.y, -pose.height / 2, to.y - from.y) + pose.height / 2,
            )

            Kind.PUSH -> still.copy(front = edge(origin.z, 0.0, to.x - from.x))

            else -> {
                var turn = Math.toDegrees(to.x - from.x)
                turn -= 360.0 * floor((turn + 180.0) / 360.0)

                val delta = if (abs(turn) < 1.0e-9) 0.0 else snap(angle + turn, angleStep) - angle

                when (handle.kind) {
                    Kind.YAW -> still.copy(yaw = delta)

                    Kind.PITCH -> still.copy(pitch = delta)

                    else -> still.copy(roll = delta)
                }
            }
        }
    }
}
