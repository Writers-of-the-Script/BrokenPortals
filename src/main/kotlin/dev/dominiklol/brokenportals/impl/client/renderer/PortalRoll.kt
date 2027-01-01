package dev.dominiklol.brokenportals.impl.client.renderer

import dev.dominiklol.brokenportals.api.PortalTransform
import net.minecraft.util.Mth
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.*

object PortalRoll {
    @JvmField
    var recoverRate = 4.0

    private var startAngle = 0f

    private val start = Quaternionf()
    private var t0 = 0L
    private var active = false

    private val IDENTITY = Quaternionf()
    private val MIN_ANGLE = Math.toRadians(0.1).toFloat()
    private const val POLE_EPS = 1e-5

    @JvmStatic
    fun onTeleport(t: PortalTransform, oldYaw: Float, oldPitch: Float) {
        val now = System.nanoTime()
        val [yaw, pitch] = t.rotateLook(oldYaw, oldPitch)
        val carried = offsetAt(now) ?: Quaternionf()

        val x = camera(yaw, pitch, 0f).conjugate()
            .mul(t.rotationQuaternion())
            .mul(camera(oldYaw, oldPitch, 0f))
            .mul(carried)
            .normalize()

        if (x.w < 0f) x.set(-x.x, -x.y, -x.z, -x.w)
        val angle = (2.0 * atan2(hypot(hypot(x.x.toDouble(), x.y.toDouble()), x.z.toDouble()), x.w.toDouble())).toFloat()
        if (!(angle >= MIN_ANGLE)) return reset()
        start.set(x)
        startAngle = angle
        t0 = now
        active = true
    }

    @JvmStatic
    fun adjust(yaw: Float, pitch: Float, roll: Float): Vector3f? {
        val q = offsetAt(System.nanoTime()) ?: return null
        val rotation = camera(yaw, pitch, roll).mul(q).normalize()
        return stableAngles(rotation, yaw)
    }

    private fun stableAngles(q: Quaternionf, yaw: Float): Vector3f {
        val x = q.x.toDouble(); val y = q.y.toDouble()
        val z = q.z.toDouble(); val w = q.w.toDouble()
        val k = 2.0 / (x * x + y * y + z * z + w * w)
        val m00 = 1.0 - k * (y * y + z * z)
        val m01 = k * (x * y - w * z)
        val m02 = k * (x * z + w * y)
        val m10 = k * (x * y + w * z)
        val m11 = 1.0 - k * (x * x + z * z)
        val m12 = k * (y * z - w * x)
        val m20 = k * (x * z - w * y)
        val m21 = k * (y * z + w * x)
        val m22 = 1.0 - k * (x * x + y * y)

        val horizontal = hypot(m02, m22)
        val outPitch = Math.toDegrees(atan2(m12, horizontal)).toFloat()
        val outYaw: Float
        val outRoll: Float
        if (horizontal < POLE_EPS) {
            outYaw = yaw
            val a = Math.PI - Math.toRadians(yaw.toDouble())
            val c = cos(a); val s = sin(a)
            outRoll = Math.toDegrees(atan2(c * m01 - s * m21, c * m00 - s * m20)).toFloat()
        } else {
            outYaw = 180f - Math.toDegrees(atan2(m02, m22)).toFloat()
            outRoll = -Math.toDegrees(atan2(m10, m11)).toFloat()
        }
        return Vector3f(yaw + Mth.wrapDegrees(outYaw - yaw), outPitch, Mth.wrapDegrees(outRoll))
    }

    @JvmStatic
    fun isActive(): Boolean = active

    @JvmStatic
    fun reset() {
        start.identity()
        active = false
    }

    private fun offsetAt(now: Long): Quaternionf? {
        if (!active) return null
        val seconds = (now - t0) / 1e9
        val remaining = exp(-recoverRate * seconds)
        if (!(startAngle * remaining >= MIN_ANGLE)) {
            reset()
            return null
        }
        return Quaternionf(start).slerp(IDENTITY, (1.0 - remaining).toFloat())
    }

    private fun camera(yaw: Float, pitch: Float, roll: Float) = Quaternionf().rotationYXZ(
        Math.PI.toFloat() - Math.toRadians(yaw.toDouble()).toFloat(),
        -Math.toRadians(pitch.toDouble()).toFloat(),
        -Math.toRadians(roll.toDouble()).toFloat(),
    )
}
