package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f

object PortalFrameCaps {
    private var plane: PortalPlane? = null
    private var owner: PortalControllerBlockEntity? = null
    private var cam: Vec3 = Vec3.ZERO
    private val capBuffer by lazy { MultiBufferSource.immediate(ByteBufferBuilder(16 * 1024)) }

    @JvmStatic
    fun begin(plane: PortalPlane?, owner: PortalControllerBlockEntity?, cam: Vec3) {
        this.plane = plane
        this.owner = owner
        this.cam = cam
    }

    @JvmStatic
    fun end() {
        plane = null
        owner = null
    }

    @JvmStatic
    fun isActive(): Boolean = owner != null

    @JvmStatic
    fun draw(view: Matrix4f) {
        val owner = owner ?: return

        PortalRenderer.drawIrisPlaceholders(view, cam, owner)

        val plane = plane ?: return
        val mv = RenderSystem.getModelViewStack()
        mv.pushMatrix()
        mv.identity()
        mv.mul(view)
        RenderSystem.applyModelViewMatrix()
        val buffers = capBuffer
        try {
            PortalRenderer.emitClipCaps(
                owner, plane, cam, buffers, PortalGeometryInterpolation.capPose(cam)
            )
            buffers.endBatch()
        } finally {
            mv.popMatrix()
            RenderSystem.applyModelViewMatrix()
        }
    }
}