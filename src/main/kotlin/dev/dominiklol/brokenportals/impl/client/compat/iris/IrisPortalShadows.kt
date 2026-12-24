package dev.dominiklol.brokenportals.impl.client.compat.iris

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.blaze3d.vertex.VertexSorting
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import net.irisshaders.iris.shadows.ShadowRenderer
import net.irisshaders.iris.uniforms.CameraUniforms
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.LightTexture
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.Sheets
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.core.Direction
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3d
import org.joml.Vector3f
import kotlin.math.abs

internal object IrisPortalShadows {
    private val buffer by lazy { MultiBufferSource.immediate(ByteBufferBuilder(16 * 1024)) }

    private val sprite: TextureAtlasSprite by lazy {
        Minecraft.getInstance().modelManager.getAtlas(InventoryMenu.BLOCK_ATLAS)
            .getSprite(ResourceLocation.withDefaultNamespace("block/black_concrete"))
    }

    @JvmStatic
    fun draw() {
        if (!IrisCompat.portalShadows) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val modelView = ShadowRenderer.MODELVIEW ?: return
        val projection = ShadowRenderer.PROJECTION ?: return

        val pairs = PortalRenderer.shadowPairs(level)
        if (pairs.isEmpty()) return

        val s = Matrix4f(modelView).invert().transformDirection(Vector3f(0f, 0f, 1f)).normalize()
        val toSun = Vec3(s.x.toDouble(), s.y.toDouble(), s.z.toDouble())
        val cam = CameraUniforms.getUnshiftedCameraPosition()
        val maxDist = IrisCompat.portalShadowDistance.toDouble()
        val margin = IrisCompat.portalShadowMargin.toDouble().coerceAtLeast(0.0)

        val vc = buffer.getBuffer(Sheets.solidBlockSheet())
        var any = false
        for (p in pairs) {
            val plane = p.planeA
            if (p.a.isInfinite) continue
            if (plane.center.distanceToSqr(cam.x, cam.y, cam.z) > maxDist * maxDist) continue

            val facing = toSun.dot(plane.normal)
            if (abs(facing) < 1e-4) continue
            if (p.openSide != 0 && facing * p.openSide > 0) continue

            quad(vc, plane, margin, cam)
            any = true
        }
        if (!any) {
            buffer.endBatch()
            return
        }

        val stack = RenderSystem.getModelViewStack()
        stack.pushMatrix()
        stack.set(modelView)
        RenderSystem.applyModelViewMatrix()
        RenderSystem.backupProjectionMatrix()
        RenderSystem.setProjectionMatrix(projection, VertexSorting.ORTHOGRAPHIC_Z)
        try {
            buffer.endBatch()
        } finally {
            RenderSystem.restoreProjectionMatrix()
            stack.popMatrix()
            RenderSystem.applyModelViewMatrix()
        }
    }

    private fun lateralAxes(axis: Direction.Axis) = when (axis) {
        Direction.Axis.X -> Direction.Axis.Y to Direction.Axis.Z
        Direction.Axis.Y -> Direction.Axis.X to Direction.Axis.Z
        Direction.Axis.Z -> Direction.Axis.X to Direction.Axis.Y
    }

    private fun point(axis: Direction.Axis, c: Double, u: Double, v: Double) = when (axis) {
        Direction.Axis.X -> Vec3(c, u, v)
        Direction.Axis.Y -> Vec3(u, c, v)
        Direction.Axis.Z -> Vec3(u, v, c)
    }

    private fun quad(vc: VertexConsumer, plane: PortalPlane, m: Double, cam: Vector3d) {
        val (ua, va) = lateralAxes(plane.axis)
        val u0 = plane.box.min(ua) - m; val u1 = plane.box.max(ua) + m
        val v0 = plane.box.min(va) - m; val v1 = plane.box.max(va) + m
        val c = plane.center.get(plane.axis)

        val corners = arrayOf(
            point(plane.axis, c, u0, v0), point(plane.axis, c, u1, v0),
            point(plane.axis, c, u1, v1), point(plane.axis, c, u0, v1),
        )
        val n = plane.normal
        for (side in intArrayOf(1, -1)) {
            val order = if (side > 0) intArrayOf(0, 1, 2, 3) else intArrayOf(3, 2, 1, 0)
            for (k in order) {
                val p = corners[k]
                vc.addVertex(
                    (p.x - cam.x).toFloat(), (p.y - cam.y).toFloat(), (p.z - cam.z).toFloat(),
                    -1,
                    if (k == 1 || k == 2) sprite.u1 else sprite.u0,
                    if (k >= 2) sprite.v1 else sprite.v0,
                    OverlayTexture.NO_OVERLAY, LightTexture.FULL_BRIGHT,
                    (n.x * side).toFloat(), (n.y * side).toFloat(), (n.z * side).toFloat(),
                )
            }
        }
    }
}