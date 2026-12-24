package dev.dominiklol.brokenportals.impl.viewing

import net.minecraft.core.Direction
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.api.PortalPlane
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object PortalViewingRules {
    const val NEAR = 4.0
    const val MAX_DISTANCE = 164.0
    const val MIN_LOOK_DOT = 0.2
    const val GRID = 4
    const val SAMPLE_SPAN = 24.0
    const val MIN_SAMPLE_SPAN = 2.0
    const val KEEPALIVE_TICKS = 40L
    const val EXPIRE_TICKS = 100L

    @JvmStatic
    fun rayTargets(eye: Vec3, look: Vec3?, plane: PortalPlane): List<Vec3> {
        val axes = Direction.Axis.entries.filter { it != plane.axis }
        val ua = axes[0]
        val va = axes[1]
        val b = plane.box
        val w = plane.center.get(plane.axis)

        val cu = eye.get(ua).coerceIn(b.min(ua), b.max(ua))
        val cv = eye.get(va).coerceIn(b.min(va), b.max(va))
        val out = ArrayList<Vec3>(GRID * GRID + 2)
        out += point(plane.axis, w, ua, cu, va, cv)

        if (look != null) {
            val denom = look.get(plane.axis)
            if (abs(denom) > 1.0e-6) {
                val t = (w - eye.get(plane.axis)) / denom
                if (t > 0.0) {
                    val hit = eye.add(look.scale(t))
                    if (plane.containsLaterally(hit)) out += hit
                }
            }
        }

        val span = (abs(eye.get(plane.axis) - w) * 1.5).coerceIn(MIN_SAMPLE_SPAN, SAMPLE_SPAN)
        val u0 = max(b.min(ua), cu - span)
        val u1 = min(b.max(ua), cu + span)
        val v0 = max(b.min(va), cv - span)
        val v1 = min(b.max(va), cv + span)
        for (i in 0 until GRID) for (j in 0 until GRID) {
            val s = 0.08 + 0.84 * i / (GRID - 1)
            val t = 0.08 + 0.84 * j / (GRID - 1)
            out += point(plane.axis, w, ua, u0 + (u1 - u0) * s, va, v0 + (v1 - v0) * t)
        }
        return out
    }

    @JvmStatic
    fun point(axis: Direction.Axis, w: Double, ua: Direction.Axis, u: Double, va: Direction.Axis, v: Double): Vec3 {
        val c = DoubleArray(3)
        c[axis.ordinal] = w
        c[ua.ordinal] = u
        c[va.ordinal] = v
        return Vec3(c[0], c[1], c[2])
    }
}