package dev.dominiklol.brokenportals.impl.client.camera

import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.CameraAccessor
import net.minecraft.client.Camera
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f

internal object CameraPose {
    class Saved(val pos: Vec3, val yaw: Float, val pitch: Float, val rotation: Quaternionf)

    fun save(camera: Camera) = Saved(camera.position, camera.yRot, camera.xRot, Quaternionf(camera.rotation()))

    fun restore(camera: Camera, s: Saved) {
        val acc = camera as CameraAccessor
        acc.`bp$SetPosition`(s.pos)
        acc.`bp$SetRotation`(s.yaw, s.pitch)
        setOrientation(camera, s.rotation)
    }

    fun fromView(camera: Camera, pos: Vec3, view: Matrix4f) {
        val acc = camera as CameraAccessor
        acc.`bp$SetPosition`(pos)

        // The raster view retains the reflection. The camera quaternion can only
        // represent a proper rotation, so remove the horizontal flip for its basis.
        val basis = if (view.determinant3x3() < 0f) Matrix4f().scaling(-1f, 1f, 1f).mul(view) else view
        val q = basis.getUnnormalizedRotation(Quaternionf()).normalize().conjugate()

        val e = q.getEulerAnglesYXZ(Vector3f())
        acc.`bp$SetRotation`(
            180f - Math.toDegrees(e.y.toDouble()).toFloat(),
            -Math.toDegrees(e.x.toDouble()).toFloat(),
        )
        setOrientation(camera, q)
    }

    fun setOrientation(camera: Camera, q: Quaternionf) {
        camera.rotation().set(q)
        camera.lookVector.set(0f, 0f, -1f).rotate(q)
        camera.upVector.set(0f, 1f, 0f).rotate(q)
        camera.leftVector.set(-1f, 0f, 0f).rotate(q)
    }
}