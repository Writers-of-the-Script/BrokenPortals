package dev.dominiklol.brokenportals.impl.client.renderer

import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.client.renderer.PortalJobCollector.PairInfo
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.Job
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sign

internal object RepeatVisibility {
    private const val CHECKS_PER_FRAME = 3
    private const val RECHECK_FRAMES = 60
    private const val FORGET_FRAMES = 1200
    private const val MOST_SAMPLES = 5
    private const val INSET = 0.02

    private data class Key(val level: ClientLevel, val entry: Long, val exit: Long, val positive: Boolean, val other: Long)

    private class Answer(
        val hidden: Boolean, val checked: Int, val entrance: PortalPlane, val exit: PortalPlane, val other: PortalPlane,
    )

    private val answers = HashMap<Key, Answer>()
    private var checkFrame = -1
    private var checks = 0

    fun clear() = answers.clear()

    fun hidden(level: ClientLevel, job: Job, eye: Vec3, other: PairInfo): Boolean {
        if (other.a.dynamicGeometry || other.a.isInfinite) return false

        val frame = PortalRenderer.frame
        if (checkFrame != frame) {
            checkFrame = frame
            checks = 0
            if (frame % FORGET_FRAMES == 0) answers.values.removeIf { frame - it.checked > FORGET_FRAMES }
        }

        val exitSide = sign(job.planeB.signedDistance(eye))
        if (exitSide == 0.0) return false

        val key = Key(level, portalKey(job.a), portalKey(job.b), exitSide > 0.0, other.keyA)
        val known = answers[key]?.takeIf { it.entrance == job.planeA && it.exit == job.planeB && it.other == other.planeA }
        if (known != null && frame - known.checked < RECHECK_FRAMES) return known.hidden
        if (checks >= CHECKS_PER_FRAME) return known?.hidden == true

        checks++
        val hidden = !visible(level, job, -exitSide, other)
        answers[key] = Answer(hidden, frame, job.planeA, job.planeB, other.planeA)
        return hidden
    }

    private fun visible(level: ClientLevel, job: Job, inward: Double, other: PairInfo): Boolean {
        val pos = BlockPos.MutableBlockPos()
        fun solid(x: Int, y: Int, z: Int): Boolean {
            pos.set(x, y, z)
            return level.getBlockState(pos).isSolidRender(level, pos)
        }

        val starts = samples(job.planeB).map { it.add(job.planeB.normal.scale(inward * INSET)) }
            .filterNot { solid(floor(it.x).toInt(), floor(it.y).toInt(), floor(it.z).toInt()) }
        val plane = other.planeA

        for (target in samples(plane)) {

            if (job.planeB.signedDistance(target) * inward <= 0.0) continue

            for (start in starts) {
                if (!other.accepts(start)) continue
                val end = target.add(plane.normal.scale(sign(plane.signedDistance(start)) * INSET))

                if (job.planeA.crosses(start, end)) continue
                if (clear(start, end, ::solid)) return true
            }
        }
        return false
    }

    private fun samples(plane: PortalPlane): List<Vec3> {
        val c = plane.corners
        val u = c[1].subtract(c[0])
        val v = c[3].subtract(c[0])
        val nu = ceil(u.length()).toInt().coerceIn(2, MOST_SAMPLES)
        val nv = ceil(v.length()).toInt().coerceIn(2, MOST_SAMPLES)
        return (0 until nu).flatMap { i ->
            (0 until nv).map { j -> c[0].add(u.scale((i + 0.5) / nu)).add(v.scale((j + 0.5) / nv)) }
        }
    }

    fun clear(from: Vec3, to: Vec3, solid: (Int, Int, Int) -> Boolean): Boolean {
        val d = to.subtract(from)
        var x = floor(from.x).toInt()
        var y = floor(from.y).toInt()
        var z = floor(from.z).toInt()

        fun next(at: Double, cell: Int, speed: Double) = when {
            speed > 0.0 -> (cell + 1 - at) / speed
            speed < 0.0 -> (cell - at) / speed
            else -> Double.MAX_VALUE
        }
        fun step(speed: Double) = if (speed == 0.0) Double.MAX_VALUE else 1.0 / kotlin.math.abs(speed)

        var tx = next(from.x, x, d.x)
        var ty = next(from.y, y, d.y)
        var tz = next(from.z, z, d.z)

        while (true) {
            if (solid(x, y, z)) return false
            if (tx <= ty && tx <= tz) {
                if (tx >= 1.0) return true
                x += if (d.x > 0.0) 1 else -1
                tx += step(d.x)
            } else if (ty <= tz) {
                if (ty >= 1.0) return true
                y += if (d.y > 0.0) 1 else -1
                ty += step(d.y)
            } else {
                if (tz >= 1.0) return true
                z += if (d.z > 0.0) 1 else -1
                tz += step(d.z)
            }
        }
    }
}
