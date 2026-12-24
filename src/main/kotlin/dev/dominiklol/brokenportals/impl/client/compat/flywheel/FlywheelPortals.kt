package dev.dominiklol.brokenportals.impl.client.compat.flywheel

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import dev.engine_room.flywheel.api.backend.RenderContext
import dev.engine_room.flywheel.api.visualization.VisualizationManager
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.RenderBuffers
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.MinecraftAccessor
import org.joml.Matrix4f
import org.joml.Matrix4fc

object FlywheelPortals {
    private val present: Boolean by lazy { PlatformUtil.isModLoaded("flywheel") }

    @JvmField
    var enabled = true

    @JvmField
    var maxDepth = Int.MAX_VALUE

    @JvmField
    var skipOcclusion = false

    @JvmStatic
    fun render(
        lr: LevelRenderer, level: ClientLevel, buffers: RenderBuffers, camera: Camera,
        view: Matrix4f, projection: Matrix4f, partial: Float, target: RenderTarget, rect: IntArray?,
    ) {
        if (!enabled || !present) return
        val mc = Minecraft.getInstance()
        if (level !== mc.level) return
        Impl.render(mc, lr, level, buffers, camera, view, projection, partial, target, rect)
    }

    private object Impl {
        fun render(
            mc: Minecraft, lr: LevelRenderer, level: ClientLevel, buffers: RenderBuffers, camera: Camera,
            view: Matrix4f, projection: Matrix4f, partial: Float, target: RenderTarget, rect: IntArray?,
        ) {
            val manager = VisualizationManager.get(level) ?: return
            val ctx = Ctx(lr, level, buffers, Matrix4f(view), Matrix4f(projection), Matrix4f(projection).mul(view), camera, partial)

            val main = mc.mainRenderTarget
            val acc = mc as MinecraftAccessor
            acc.`bp$setMainRenderTarget`(target)
            try {
                target.bindWrite(false)
                skipOcclusion = true
                manager.renderDispatcher().afterEntities(ctx)
            } finally {
                skipOcclusion = false
                acc.`bp$setMainRenderTarget`(main)
                target.bindWrite(false)
                if (rect == null) RenderSystem.disableScissor()
                else RenderSystem.enableScissor(rect[0], rect[1], rect[2], rect[3])
            }
        }
    }

    private class Ctx(
        private val renderer: LevelRenderer,
        private val level: ClientLevel,
        private val buffers: RenderBuffers,
        private val modelView: Matrix4f,
        private val projection: Matrix4f,
        private val viewProjection: Matrix4f,
        private val camera: Camera,
        private val partialTick: Float,
    ) : RenderContext {
        override fun renderer() = renderer
        override fun level() = level
        override fun buffers() = buffers
        override fun modelView(): Matrix4fc = modelView
        override fun projection(): Matrix4fc = projection
        override fun viewProjection(): Matrix4fc = viewProjection
        override fun camera() = camera
        override fun partialTick() = partialTick
    }
}
