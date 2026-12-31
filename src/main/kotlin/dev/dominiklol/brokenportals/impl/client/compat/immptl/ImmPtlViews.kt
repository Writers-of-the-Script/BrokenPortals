package dev.dominiklol.brokenportals.impl.client.compat.immptl

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.platform.Lighting
import com.mojang.blaze3d.shaders.FogShape
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.BPConstants
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.MinecraftAccessor
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.impl.compat.immersivePtl.ImmPtlCompat
import org.joml.Matrix4f
import org.lwjgl.opengl.GL11
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.*
import kotlin.math.sign

// this is limited ImmPtl compat, considering IP is kind of deprecated mod, I haven't given it too much time,
// but it should work in the meantime. ALL OF THIS IS DONE THROUGH REFLECTION SO IT IS A BRITTLE HACK!!
// also this probably sucks

internal object ImmPtlViews {
    @JvmField
    var maxDepth = 2

    private val logger = LogUtils.getLogger()

    private val api: Api? by lazy {
        val installed = BPConstants.hasIMMPTL

        if (!installed) null else try {
            Api()
        } catch (e: ReflectiveOperationException) {
            logger.warn("[portal] this version of Immersive Portals is not supported inside of portal views", e)
            null
        }
    }

    private fun usable(level: ClientLevel, depth: Int): Boolean =
        depth <= maxDepth && level === Minecraft.getInstance().level && !ImmPtlCompat.isRenderingPortal()

    private var suspended = false
    private var savedCulling = false
    private var savedSodiumCuller: Any? = null

    fun suspendCulling() {
        val api = api ?: return
        if (suspended) return
        suspended = true
        savedCulling = api.culling
        savedSodiumCuller = api.sodiumCuller
        api.culling = false
        api.sodiumCuller = null
    }

    fun resumeCulling() {
        val api = api ?: return
        if (!suspended) return
        suspended = false
        api.culling = savedCulling
        api.sodiumCuller = savedSodiumCuller
        savedSodiumCuller = null
    }

    fun prepareTarget(level: ClientLevel, target: RenderTarget, depth: Int) {
        val api = if (usable(level, depth)) api ?: return else return
        val renderer = api.renderer() ?: return
        if (api.setStencil(target, api.usesStencil(renderer))) target.setFilterMode(GL11.GL_LINEAR)
    }

    fun render(
        level: ClientLevel, camera: Camera, view: Matrix4f, exit: PortalPlane, key: Long, depth: Int, target: RenderTarget,
        beforeDrawing: () -> Unit,
    ): Boolean {
        val api = if (usable(level, depth)) api ?: return false else return false
        val renderer = api.renderer() ?: return false
        if (view.determinant3x3() < 0f || api.originalCamera() !== camera) return false

        val mc = Minecraft.getInstance()
        val main = mc.mainRenderTarget
        val fog = PortalRenderer.Fog.capture()
        var stencil = false
        var started = false

        api.pushView(level, camera.position, Matrix4f(view), UUID(IDS, key))
        try {
            val portals = api.portals(renderer, view).filter { inFront((it as Entity).boundingBox, exit, camera.position) }
            if (portals.isEmpty()) return false

            stencil = GL11.glIsEnabled(GL11.GL_STENCIL_TEST)
            started = true
            (mc as MinecraftAccessor).`bp$setMainRenderTarget`(target)

            beforeDrawing()
            resumeCulling()

            api.prepare(renderer)

            for (portal in portals) api.draw(renderer, portal, view)

            return true
        } finally {
            api.popView()
            if (started) {
                suspendCulling()
                (mc as MinecraftAccessor).`bp$setMainRenderTarget`(main)

                GL11.glStencilMask(0xFF)
                GL11.glStencilFunc(GL11.GL_ALWAYS, 0, 0xFF)
                GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP)

                if (stencil) GL11.glEnable(GL11.GL_STENCIL_TEST) else GL11.glDisable(GL11.GL_STENCIL_TEST)
                restore(mc, level, camera, fog)
            }
        }
    }

    private fun restore(mc: Minecraft, level: ClientLevel, camera: Camera, fog: PortalRenderer.Fog) {
        RenderSystem.setShaderFogStart(fog.start)
        RenderSystem.setShaderFogEnd(fog.end)
        RenderSystem.setShaderFogShape(if (fog.shape == 0) FogShape.SPHERE else FogShape.CYLINDER)
        RenderSystem.setShaderFogColor(fog.color[0], fog.color[1], fog.color[2], fog.color[3])
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
        RenderSystem.colorMask(true, true, true, true)
        RenderSystem.depthMask(true)
        RenderSystem.enableCull()
        RenderSystem.disableBlend()
        RenderSystem.defaultBlendFunc()
        if (level.effects().constantAmbientLight()) Lighting.setupNetherLevel() else Lighting.setupLevel()
        @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
        mc.blockEntityRenderDispatcher.prepare(level, camera, mc.hitResult)
    }

    private fun inFront(box: AABB, exit: PortalPlane, eye: Vec3): Boolean {
        val away = -sign(exit.signedDistance(eye))
        for (x in doubleArrayOf(box.minX, box.maxX)) for (y in doubleArrayOf(box.minY, box.maxY)) for (z in doubleArrayOf(box.minZ, box.maxZ)) {
            if (exit.signedDistance(Vec3(x, y, z)) * away > MIN_IN_FRONT) return true
        }
        return false
    }

    private const val MIN_IN_FRONT = 0.25
    private const val IDS = 0x62705F766965774CL

    private class Api {
        private val rendererField = type("IPCGlobal").getField("renderer")
        private val cullingField = type("IPCGlobal").getField("doUseAdvancedFrustumCulling")
        private val sodiumCullerField = type("compat.sodium_compatibility.SodiumInterface").getField("frustumCuller")

        var culling: Boolean
            get() = cullingField.getBoolean(null)
            set(value) = cullingField.setBoolean(null, value)

        var sodiumCuller: Any?
            get() = sodiumCullerField.get(null)
            set(value) = sodiumCullerField.set(null, value)

        private val stencilRenderer = type("render.renderer.RendererUsingStencil")
        private val bufferRenderer = type("render.renderer.RendererUsingFrameBuffer")

        private val base = type("render.renderer.PortalRenderer")
        private val getPortals = method(base, "getPortalsToRender", 1)
        private val prepare = method(base, "prepareRendering", 0)
        private val drawStencil = method(stencilRenderer, "doRenderPortal", 2)
        private val drawBuffer = method(bufferRenderer, "doRenderPortal", 2)

        private val camera = type("render.context_management.RenderStates").getField("originalCamera")

        private val info = type("render.context_management.WorldRenderInfo")
        private val builder = type($$"render.context_management.WorldRenderInfo$Builder")
        private val newBuilder = builder.getConstructor()
        private val setWorld = method(builder, "setWorld", 1)
        private val setCameraPos = method(builder, "setCameraPos", 1)
        private val setTransformation = method(builder, "setCameraTransformation", 1)
        private val setOverwrite = method(builder, "setOverwriteCameraTransformation", 1)
        private val setDescription = method(builder, "setDescription", 1)
        private val build = method(builder, "build", 0)
        private val push = method(info, "pushRenderInfo", 1)
        private val pop = method(info, "popRenderInfo", 0)

        private val helper = runCatching { type("compat.IPPortingLibCompat") }.getOrNull()
        private val hasStencil = if (helper != null) method(helper, "getIsStencilEnabled", 1)
        else method(RenderTarget::class.java, "isStencilEnabled", 0)
        private val changeStencil = if (helper != null) method(helper, "setIsStencilEnabled", 2)
        else method(RenderTarget::class.java, "enableStencil", 0)

        fun renderer(): Any? = rendererField.get(null)?.takeIf { it.javaClass == stencilRenderer || it.javaClass == bufferRenderer }

        fun usesStencil(renderer: Any) = renderer.javaClass == stencilRenderer

        fun setStencil(target: RenderTarget, on: Boolean): Boolean {
            val has = (if (helper != null) hasStencil.call(null, target) else hasStencil.call(target)) as Boolean
            if (has == on || (helper == null && !on)) return false
            if (helper != null) changeStencil.call(null, target, on) else changeStencil.call(target)
            return true
        }

        fun originalCamera(): Any? = camera.get(null)

        fun portals(renderer: Any, view: Matrix4f): List<Any> = (getPortals.call(renderer, view) as List<*>).filterNotNull()

        fun prepare(renderer: Any) { prepare.call(renderer) }

        fun draw(renderer: Any, portal: Any, view: Matrix4f) {
            (if (usesStencil(renderer)) drawStencil else drawBuffer).call(renderer, portal, view)
        }

        fun pushView(level: ClientLevel, pos: Vec3, view: Matrix4f, id: UUID) {
            val b = newBuilder.newInstance()
            setWorld.call(b, level)
            setCameraPos.call(b, pos)
            setTransformation.call(b, view)
            setOverwrite.call(b, true)
            setDescription.call(b, id)
            push.call(null, build.call(b))
        }

        fun popView() { pop.call(null) }

        private fun Method.call(on: Any?, vararg args: Any?): Any? = try {
            invoke(on, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }

        private fun type(name: String): Class<*> = Class.forName("qouteall.imm_ptl.core.$name")

        private fun method(owner: Class<*>, name: String, parameters: Int): Method =
            (owner.declaredMethods.firstOrNull { it.name == name && it.parameterCount == parameters && !it.isBridge }
                ?: throw NoSuchMethodException("${owner.name}.$name")).also { it.isAccessible = true }
    }
}
