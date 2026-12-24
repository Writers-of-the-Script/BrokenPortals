package dev.dominiklol.brokenportals.impl.client.compat.dh

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import net.irisshaders.iris.api.v0.IrisApi
import net.minecraft.client.Minecraft
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.MinecraftAccessor
import org.joml.Matrix4f
import org.lwjgl.opengl.GL11

object DhPortalLods {
    @JvmField
    var clipScale = 0.75f

    @JvmField
    var depthBias = 0.01f

    @JvmField
    var keepMainFade = false

    @JvmField
    var writeDepth = true

    @JvmStatic
    var isActive = false
        private set

    @JvmField
    var occludeWithLods = true

    private var ranThisFrame = false

    private val dhLoaded by lazy { PlatformUtil.isModLoadedEarly("distanthorizons") }
    private val irisLoaded by lazy { PlatformUtil.isModLoadedEarly("iris") }

    private var savedMain: RenderTarget? = null
    private var target: RenderTarget? = null
    private var rect: IntArray? = null
    internal val projection = Matrix4f()

    fun eligible(mc: Minecraft, target: RenderTarget, vView: Matrix4f, depth: Int): Boolean {
        if (!PortalRenderer.portalLods || !dhLoaded || depth != 1) return false
        val main = mc.mainRenderTarget

        if (target.width != main.width || target.height != main.height) return false

        if (vView.determinant3x3() <= 0f) return false
        if (irisLoaded && shaderPackInUse()) return false
        return true
    }

    private fun shaderPackInUse(): Boolean = IrisApi.getInstance().isShaderPackInUse

    inline fun <T> around(
        mc: Minecraft,
        target: RenderTarget,
        rect: IntArray?,
        plainProjection: Matrix4f,
        vView: Matrix4f,
        depth: Int,
        body: () -> T
    ): T {
        if (!eligible(mc, target, vView, depth)) return body()
        begin(mc, target, rect, plainProjection)
        try {
            return body()
        } finally {
            end(mc)
        }
    }

    fun beforePortals(mc: Minecraft) {
        if (!dhLoaded || !occludeWithLods) return
        if (DhPortalCompat.writeMainLodDepth(mc.mainRenderTarget)) ranThisFrame = true
    }

    @PublishedApi
    internal fun begin(mc: Minecraft, target: RenderTarget, rect: IntArray?, plainProjection: Matrix4f) {
        savedMain = mc.mainRenderTarget
        (mc as MinecraftAccessor).`bp$setMainRenderTarget`(target)
        this.target = target
        this.rect = rect
        projection.set(plainProjection)
        isActive = true
    }

    @PublishedApi
    internal fun end(mc: Minecraft) {
        isActive = false
        savedMain?.let { (mc as MinecraftAccessor).`bp$setMainRenderTarget`(it) }
        savedMain = null
        target = null
        rect = null
    }

    @JvmStatic
    fun onMainLods() {
        ranThisFrame = false
    }

    @JvmStatic
    fun beforePortalLods(): Boolean {
        if (!isActive) return false
        ranThisFrame = true
        return true
    }

    @JvmStatic
    fun afterPortalLods() {
        if (!isActive) return
        target?.bindWrite(true)
        val r = rect
        if (r != null) RenderSystem.enableScissor(r[0], r[1], r[2], r[3]) else RenderSystem.disableScissor()
        RenderSystem.enableDepthTest()
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
        RenderSystem.depthMask(true)
        RenderSystem.colorMask(true, true, true, true)
        RenderSystem.enableCull()
        if (writeDepth) DhPortalCompat.writeLodDepth()
    }

    fun refreshingLightmap(block: Runnable) {
        if (dhLoaded) DhPortalCompat.withLightmapForCurrentLevel(block) else block.run()
    }

    @JvmStatic
    fun skipMainFade(): Boolean = ranThisFrame && !keepMainFade
}
