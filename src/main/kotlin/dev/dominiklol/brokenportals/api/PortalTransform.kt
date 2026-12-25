package dev.dominiklol.brokenportals.api

import dev.dominiklol.brokenportals.api.math.Mat3i
import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix3d
import org.joml.Matrix4f
import org.joml.Quaterniond
import org.joml.Quaternionf
import org.joml.Vector3d
import java.lang.Math
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2

class PortalTransform(
    rotation: Matrix3d,
    private val fromCenter: Vec3,
    private val toCenter: Vec3,
    lookRotation: Matrix3d = rotation,
) {
    private val m = Matrix3d(rotation)
    private val mInv = Matrix3d(rotation).transpose()
    private val look = Matrix3d(lookRotation)

    val isTranslation: Boolean = isIdentity(m)

    fun point(p: Vec3): Vec3 = toCenter.add(apply(m, p.subtract(fromCenter)))
    fun vector(v: Vec3): Vec3 = apply(m, v)

    fun lookVector(v: Vec3): Vec3 = apply(look, v)   // NEW

    fun direction(d: Direction): Direction {
        val v = vector(Vec3(d.stepX.toDouble(), d.stepY.toDouble(), d.stepZ.toDouble()))
        return Direction.getNearest(v.x.toFloat(), v.y.toFloat(), v.z.toFloat())
    }

    fun viewMatrix(view: Matrix4f): Matrix4f = Matrix4f(view).mul(toMatrix4f(mInv))

    fun rotationQuaternion(): Quaternionf {
        val q = Quaterniond().setFromNormalized(m)
        return Quaternionf(q.x.toFloat(), q.y.toFloat(), q.z.toFloat(), q.w.toFloat())
    }

    fun rotateLook(yaw: Float, pitch: Float): Pair<Float, Float> {
        val f = lookVector(Vec3.directionFromRotation(pitch, yaw)).normalize()
        val newPitch = Math.toDegrees(asin((-f.y).coerceIn(-1.0, 1.0)))

        val newYaw = if (f.x * f.x + f.z * f.z > 1e-6) {
            Math.toDegrees(atan2(-f.x, f.z))
        } else {
            val u = lookVector(Vec3.directionFromRotation(pitch - 90f, yaw)).normalize()
            val s = if (newPitch > 0) 1.0 else -1.0
            val hx = u.x * s
            val hz = u.z * s
            if (hx * hx + hz * hz > 1e-8) Math.toDegrees(atan2(-hx, hz)) else yaw.toDouble()
        }
        return newYaw.toFloat() to newPitch.toFloat()
    }

    companion object {
        internal fun reflection(plane: PortalPlane): PortalTransform {
            val n = plane.normal
            val reflection = Matrix3d().scaling(1.0 - 2.0 * n.x * n.x, 1.0 - 2.0 * n.y * n.y, 1.0 - 2.0 * n.z * n.z)
            return PortalTransform(reflection, plane.center, plane.center)
        }

        internal fun sameApertureSize(
            boxA: AABB, a: PortalOrientation, axisA: Direction.Axis,
            boxB: AABB, b: PortalOrientation, axisB: Direction.Axis,
        ): Boolean {
            if (!a.isValid || !b.isValid) return false
            val r = b.matrix.mul(a.matrix.transpose())
            val normal = r.transform(Direction.fromAxisAndDirection(axisA, Direction.AxisDirection.POSITIVE))
            if (normal.axis != axisB) return false
            val size = r.transform(Vec3(boxA.xsize, boxA.ysize, boxA.zsize))
            return Direction.Axis.entries.all { axis ->
                axis == axisB || abs(abs(size.get(axis)) - (boxB.max(axis) - boxB.min(axis))) <= 1e-6
            }
        }

        @JvmOverloads
        fun between(
            boxA: AABB, a: PortalOrientation, rollA: Float,
            boxB: AABB, b: PortalOrientation, rollB: Float,
            axisA: Direction.Axis = a.front.axis, axisB: Direction.Axis = b.front.axis,
            allowUnequalApertures: Boolean = false,
        ): PortalTransform? {
            if (!a.isValid || !b.isValid || a.mirrored != b.mirrored) return null

            val r = b.matrix.mul(a.matrix.transpose())
            if (r.determinant != 1) return null

            if (allowUnequalApertures) {
                if (r.transform(Direction.fromAxisAndDirection(axisA, Direction.AxisDirection.POSITIVE)).axis != axisB) return null
            } else if (!sameApertureSize(boxA, a, axisA, boxB, b, axisB)) return null

            val base = toMatrix3d(r)
            var m = Matrix3d(base)
            if (rollA != 0f || rollB != 0f) {
                val undoA = Matrix3d().rotation(Math.toRadians(-rollA.toDouble()), normal(a.front))
                val applyB = Matrix3d().rotation(Math.toRadians(rollB.toDouble()), normal(b.front))
                m = applyB.mul(m).mul(undoA)
            }
            return PortalTransform(m, boxA.center, boxB.center, base)   // CHANGED
        }

        private fun normal(d: Direction) = Vector3d(d.stepX.toDouble(), d.stepY.toDouble(), d.stepZ.toDouble())

        private fun toMatrix3d(r: Mat3i) = Matrix3d(
            r[0, 0].toDouble(), r[1, 0].toDouble(), r[2, 0].toDouble(),
            r[0, 1].toDouble(), r[1, 1].toDouble(), r[2, 1].toDouble(),
            r[0, 2].toDouble(), r[1, 2].toDouble(), r[2, 2].toDouble(),
        )

        private fun toMatrix4f(m: Matrix3d) = Matrix4f(
            m.m00.toFloat(), m.m01.toFloat(), m.m02.toFloat(), 0f,
            m.m10.toFloat(), m.m11.toFloat(), m.m12.toFloat(), 0f,
            m.m20.toFloat(), m.m21.toFloat(), m.m22.toFloat(), 0f,
            0f, 0f, 0f, 1f
        )

        private fun apply(m: Matrix3d, v: Vec3): Vec3 {
            val r = m.transform(Vector3d(v.x, v.y, v.z))
            return Vec3(r.x, r.y, r.z)
        }

        private fun isIdentity(m: Matrix3d): Boolean {
            val e = 1e-9
            return abs(m.m00 - 1) < e && abs(m.m11 - 1) < e && abs(m.m22 - 1) < e &&
                abs(m.m01) < e && abs(m.m02) < e && abs(m.m10) < e && abs(m.m12) < e && abs(m.m20) < e && abs(m.m21) < e
        }
    }
}