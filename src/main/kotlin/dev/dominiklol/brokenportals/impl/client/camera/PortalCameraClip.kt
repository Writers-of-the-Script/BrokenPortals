package dev.dominiklol.brokenportals.impl.client.camera

import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.dsl.MC
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import org.joml.Vector3f
import kotlin.math.max
import kotlin.math.min

object PortalCameraClip {
    @JvmField
    var margin = 0.2

    @JvmStatic
    fun clamp(eye: Vec3, forwards: Vector3f, zoom: Float): Float {
        if (zoom <= 0f) return zoom
        val level = MC.level ?: return zoom

        val back = Vec3(-forwards.x().toDouble(), -forwards.y().toDouble(), -forwards.z().toDouble())
        val reach = zoom + margin
        val end = eye.add(back.scale(reach))

        var allowed = zoom.toDouble()
        for (be in ClientPortalRegistry.snapshot(level)) {
            if (!be.shouldRender || be.linkedPos == null || !be.acceptsFrom(eye)) continue
            val plane = be.portalPlane

            val da = plane.signedDistance(eye)
            val db = plane.signedDistance(end)
            if ((da >= 0.0) == (db >= 0.0)) continue

            val f = da / (da - db)
            val hit = eye.lerp(end, f)
            if (!plane.containsLaterally(hit, margin)) continue

            allowed = min(allowed, max(0.0, f * reach - margin))
        }
        return allowed.toFloat()
    }
}