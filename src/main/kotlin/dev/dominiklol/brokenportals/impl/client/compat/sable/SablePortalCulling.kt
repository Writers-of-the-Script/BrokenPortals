package dev.dominiklol.brokenportals.impl.client.compat.sable

import com.mojang.blaze3d.systems.RenderSystem
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.sublevel.render.dispatcher.SubLevelRenderDispatcher
import dev.ryanhcode.sable.sublevel.render.dispatcher.VanillaSubLevelRenderDispatcher
import foundry.veil.api.client.render.VeilRenderBridge
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import org.joml.Matrix4f
import java.lang.reflect.Field

object SablePortalCulling {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    private var mainLevel: ClientLevel? = null
    private var mainPos: Vec3? = null
    private var mainFrustum: Frustum? = null
    private var dirty = false

    @JvmStatic
    fun saveMain(level: ClientLevel, cameraPos: Vec3, frustum: Frustum) {
        if (!loaded) return
        mainLevel = level
        mainPos = cameraPos
        mainFrustum = frustum
        dirty = false
    }

    @JvmStatic
    fun cullFor(level: ClientLevel, cameraPos: Vec3, frustum: Frustum) {
        if (!loaded) return
        dirty = true
        Impl.cull(level, cameraPos, frustum)
    }

    @JvmStatic
    fun restoreMain() {
        if (!loaded || !dirty) return
        val level = mainLevel ?: return
        val pos = mainPos ?: return
        val frustum = mainFrustum ?: return
        dirty = false
        Impl.cull(level, pos, frustum)
    }

    @JvmStatic
    fun endPortals() {
        restoreMain()
        mainLevel = null
        mainPos = null
        mainFrustum = null
    }

    @JvmStatic
    fun renderAfterSections(level: ClientLevel, cameraPos: Vec3, modelView: Matrix4f, projection: Matrix4f, partialTick: Float) {
        if (!loaded) return
        Impl.renderAfterSections(level, cameraPos, modelView, projection, partialTick)
    }

    @Suppress("UnstableApiUsage")
    private object Impl {
        private val singleBlockLayers: Field? by lazy {
            runCatching {
                VanillaSubLevelRenderDispatcher::class.java.getDeclaredField("singleBlockLayers").apply { isAccessible = true }
            }.getOrNull()
        }

        @Suppress("UNCHECKED_CAST")
        private fun queueOf(dispatcher: SubLevelRenderDispatcher): MutableSet<RenderType>? =
            if (dispatcher is VanillaSubLevelRenderDispatcher) singleBlockLayers?.get(dispatcher) as? MutableSet<RenderType> else null

        fun renderAfterSections(level: ClientLevel, pos: Vec3, modelView: Matrix4f, projection: Matrix4f, partialTick: Float) {
            val subLevels = SubLevelContainer.getContainer(level)?.allSubLevels ?: return
            if (subLevels.isEmpty()) return
            val dispatcher = SubLevelRenderDispatcher.get()
            val queue = queueOf(dispatcher)
            val keep = queue?.let { LinkedHashSet(it) }
            val stack = RenderSystem.getModelViewStack()
            stack.pushMatrix()
            stack.identity()
            RenderSystem.applyModelViewMatrix()
            try {
                dispatcher.renderAfterSections(
                    subLevels, pos.x, pos.y, pos.z, Matrix4f(modelView), Matrix4f(projection), partialTick
                )
            } finally {
                stack.popMatrix()
                RenderSystem.applyModelViewMatrix()
                if (queue != null && keep != null) queue.addAll(keep)
            }
        }

        fun cull(level: ClientLevel, pos: Vec3, frustum: Frustum) {
            val subLevels = SubLevelContainer.getContainer(level)?.allSubLevels ?: return
            if (subLevels.isEmpty()) return
            val spectator = Minecraft.getInstance().player?.isSpectator == true
            SubLevelRenderDispatcher.get().updateCulling(
                subLevels, pos.x, pos.y, pos.z, VeilRenderBridge.create(frustum), spectator
            )
        }
    }
}