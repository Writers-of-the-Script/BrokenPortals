package dev.dominiklol.brokenportals.impl.client.renderer

import dev.dominiklol.brokenportals.api.PortalTransform
import net.minecraft.world.phys.Vec3
import kotlin.math.max
import kotlin.math.min

object PortalExitSmoothing {
    private const val MAX_DURATION_NS = 700_000_000L
    private const val ROLLED_DURATION_NS = 350_000_000L
    private const val BLEND_DISTANCE = 1.75
    private const val MAX_SMOOTHED = 1.5

    private var offset = Vec3.ZERO
    private var start = 0L
    private var anchor: Vec3? = null
    private var progress = 0.0
    private var rolled = false
    private var firstSample = false

    private var last = Vec3.ZERO

    @JvmStatic
    fun carried(t: PortalTransform): Vec3 = if (last === Vec3.ZERO) Vec3.ZERO else t.vector(last)

    @JvmStatic
    @JvmOverloads
    fun onShift(shift: Vec3, carried: Vec3 = Vec3.ZERO, limitVertical: Boolean = false) {
        val target = carried.subtract(shift)
        reset()

        val lengthSqr = target.lengthSqr()
        if (!lengthSqr.isFinite() || lengthSqr < 1e-6) return
        if (!limitVertical && lengthSqr > MAX_SMOOTHED * MAX_SMOOTHED) return

        offset = target
        rolled = limitVertical
        start = System.nanoTime()
        firstSample = true
        last = target
    }

    internal fun limitInwardOffset(outward: Vec3, clearance: Double) {
        val normalOffset = offset.dot(outward)
        if (normalOffset >= -clearance) return
        offset = offset.add(outward.scale(-clearance - normalOffset))
        if (offset.lengthSqr() < 1e-6) reset() else last = offset
    }

    @JvmStatic
    fun current(eye: Vec3): Vec3 {
        if (offset === Vec3.ZERO) return Vec3.ZERO
        val now = System.nanoTime()

        if (firstSample) {
            firstSample = false
            start = now
            anchor = eye
            return offset.also { last = it }
        }
        val elapsed = (now - start).toDouble()
        val byTime = elapsed / if (rolled) ROLLED_DURATION_NS else MAX_DURATION_NS

        val next = if (rolled) byTime else {
            val a = anchor ?: eye.also { anchor = it }
            max(byTime, a.distanceTo(eye) / BLEND_DISTANCE)
        }
        progress = min(1.0, max(progress, next))
        if (progress >= 1.0) {
            reset()
            return Vec3.ZERO
        }

        val t = progress
        val k = 1.0 - t * t * (3.0 - 2.0 * t)

        return offset.scale(k).also { last = it }
    }

    @JvmStatic
    fun reset() {
        offset = Vec3.ZERO
        anchor = null
        progress = 0.0
        rolled = false
        firstSample = false
        last = Vec3.ZERO
    }
}
