package dev.dominiklol.brokenportals.impl.client.compat.dh

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.logging.LogUtils
import com.seibel.distanthorizons.api.DhApi
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f
import com.seibel.distanthorizons.core.api.internal.ClientApi
import com.seibel.distanthorizons.core.util.math.DhMat4f
import org.joml.Matrix4f

object DhPortalCompat {
    private val LOGGER = LogUtils.getLogger()
    private val plain = DhMat4f()

    private val dhProjection = Matrix4f()
    private val mcProjection = Matrix4f()

    private val mainDhProjection = Matrix4f()
    private val mainMcProjection = Matrix4f()
    private var mainCaptured = false

    @JvmStatic
    fun plainProjection(): DhMat4f {
        val src: Matrix4f = DhPortalLods.projection
        val m = plain
        m.m00 = src.m00(); m.m01 = src.m10(); m.m02 = src.m20(); m.m03 = src.m30()
        m.m10 = src.m01(); m.m11 = src.m11(); m.m12 = src.m21(); m.m13 = src.m31()
        m.m20 = src.m02(); m.m21 = src.m12(); m.m22 = src.m22(); m.m23 = src.m32()
        m.m30 = src.m03(); m.m31 = src.m13(); m.m32 = src.m23(); m.m33 = src.m33()
        return m
    }

    @JvmStatic
    fun capture(dhProj: DhApiMat4f, mcProj: DhApiMat4f) {
        toJoml(dhProj, dhProjection)
        toJoml(mcProj, mcProjection)
    }

    @JvmStatic
    fun captureMain(dhProj: DhApiMat4f, mcProj: DhApiMat4f) {
        toJoml(dhProj, mainDhProjection)
        toJoml(mcProj, mainMcProjection)
        mainCaptured = true
    }

    private fun toJoml(m: DhApiMat4f, dst: Matrix4f) {
        dst.set(
            m.m00, m.m10, m.m20, m.m30,
            m.m01, m.m11, m.m21, m.m31,
            m.m02, m.m12, m.m22, m.m32,
            m.m03, m.m13, m.m23, m.m33
        )
    }

    @Suppress("DEPRECATION")
    private fun depthTexture(): Int? {
        val tex = try {
            val result = DhApi.Delayed.renderProxy.dhDepthTextureId
            if (!result.success) {
                LOGGER.warn("[portal] DH didn't give its depth texture ({}), entities will show through LODs", result.message)
                DhPortalLods.writeDepth = false
                return null
            }
            result.payload ?: return null
        } catch (t: Throwable) {
            LOGGER.warn("[portal] couldn't get DH's depth texture, entities will show through LODs", t)
            DhPortalLods.writeDepth = false
            return null
        }
        return if (tex > 0) tex else null
    }

    @JvmStatic
    fun writeLodDepth() {
        val tex = depthTexture() ?: return
        LodDepthWriter.draw(tex, Matrix4f(dhProjection).invert(), mcProjection)
    }

    @JvmStatic
    fun writeMainLodDepth(target: RenderTarget): Boolean {
        if (!mainCaptured) return false
        mainCaptured = false
        val tex = depthTexture() ?: return false
        target.bindWrite(true)
        RenderSystem.disableScissor()
        LodDepthWriter.draw(tex, Matrix4f(mainDhProjection).invert(), mainMcProjection)
        return true
    }

    @JvmStatic
    fun withLightmapForCurrentLevel(block: Runnable) {
        val state = ClientApi.RENDER_STATE
        val saved = state.clientLevelWrapper
        state.clientLevelWrapper = null
        try {
            block.run()
        } finally {
            state.clientLevelWrapper = saved
        }
    }
}