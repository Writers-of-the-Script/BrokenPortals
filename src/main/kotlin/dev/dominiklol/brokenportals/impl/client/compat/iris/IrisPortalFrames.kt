package dev.dominiklol.brokenportals.impl.client.compat.iris

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexSorting
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.interact.PortalPick
import dev.dominiklol.brokenportals.impl.client.renderer.PortalClip
import dev.dominiklol.brokenportals.impl.client.renderer.PortalFrameCaps
import dev.dominiklol.brokenportals.impl.client.renderer.PortalGpuProfiler
import dev.dominiklol.brokenportals.impl.client.renderer.PortalGpuProfiler.Stage
import dev.dominiklol.brokenportals.impl.compat.iris.CameraTrackerExt
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.CameraAccessor
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.GameRendererAccessor
import dev.dominiklol.brokenportals.impl.mixin.compat.iris.IrisFrameCounterAccessor
import net.irisshaders.iris.Iris
import net.irisshaders.iris.gl.blending.DepthColorStorage
import net.irisshaders.iris.pipeline.IrisRenderingPipeline
import net.irisshaders.iris.pipeline.WorldRenderingPipeline
import net.irisshaders.iris.uniforms.CapturedRenderingState
import net.irisshaders.iris.uniforms.SystemTimeUniforms
import net.minecraft.client.Camera
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL30
import java.util.*
import java.util.function.BooleanSupplier
import kotlin.math.abs

object IrisPortalFrames {
    private val LOGGER = LogUtils.getLogger()

    private const val COUNTER_OFFSET = 360_360
    private const val COUNTER_WRAP = 720_720

    private var inFrame = false
    private var foreignPipeline = false
    private var viewKey = 0L
    private var viewDepth = 0

    @JvmStatic
    var skipEntities = false
        private set

    @JvmStatic
    var skipSelf = false
        private set

    @JvmStatic
    fun isInFrame(): Boolean = inFrame

    @JvmStatic
    fun currentViewKey(): Long = viewKey

    @JvmStatic
    fun currentDepth(): Int = viewDepth

    @JvmStatic
    fun currentBatch(): Int = batch

    @JvmStatic
    fun shouldFreezeSharedState(): Boolean = inFrame && !foreignPipeline

    private var viewDistance = 0f

    @JvmStatic
    fun renderDistance(normal: Int): Int =
        if (inFrame && viewDistance > 0f) minOf(normal, viewDistance.toInt()) else normal

    private var refreshingCustomUniforms = false

    @JvmStatic
    fun shouldHoldSmoothing(): Boolean = shouldFreezeSharedState() || refreshingCustomUniforms

    private val trackers = IdentityHashMap<CameraTrackerExt, DoubleArray>()

    @JvmStatic
    fun rememberTracker(tracker: CameraTrackerExt) {
        trackers.computeIfAbsent(tracker) { it.`bp$save`() }
    }

    private var batchOpen = false
    private var backup: TextureTarget? = null
    private var homeLevel: ClientLevel? = null
    private var homePipeline: WorldRenderingPipeline? = null
    private var savedCounter = 0
    private var serial = 0
    private var savedRenderHand = true
    private val savedGbufferModelView = Matrix4f()
    private val savedGbufferProjection = Matrix4f()
    private val savedRenderSystemProjection = Matrix4f()
    private var depthBlitFailed = false

    val hasDepth: Boolean get() = !depthBlitFailed

    private var batch = 0

    private var frontFaceBatch = -1
    private var frontFaceCw = false

    @JvmStatic
    fun frontFaceClockwise(): Boolean {
        if (frontFaceBatch != batch) {
            frontFaceBatch = batch
            frontFaceCw = GL11.glGetInteger(GL11.GL_FRONT_FACE) == GL11.GL_CW
        }
        return frontFaceCw
    }

    @JvmStatic
    fun timePass(pass: Int, body: Runnable) {
        if (!inFrame) return body.run()
        if (pass == 3) {
            IrisPassScissor.suppress()
            try { body.run() } finally { IrisPassScissor.unsuppress() }
            return
        }
        val stage = when (pass) { 0 -> Stage.IRIS_SHADOW; 1 -> Stage.IRIS_DEFERRED; else -> Stage.IRIS_COMPOSITE }

        val shadow = pass == 0
        if (shadow) IrisPassScissor.suppress() else IrisPassScissor.enterPasses()

        try {
            PortalGpuProfiler.measure(stage) { body.run() }
        } finally {
            if (shadow) IrisPassScissor.unsuppress() else IrisPassScissor.exitPasses()
        }
    }

    fun compositeTarget(): TextureTarget = checkNotNull(backup) { "compositeTarget outside a batch" }

    private fun counter() = SystemTimeUniforms.COUNTER as IrisFrameCounterAccessor

    private var drawingSky = false

    @JvmStatic
    fun renderSkyUnclipped(draw: Runnable) {
        if (!inFrame || drawingSky || !PortalClip.isActive()) return draw.run()
        drawingSky = true
        try {
            PortalClip.onProgramUnbound()
            draw.run()
        } finally {
            drawingSky = false
            PortalClip.onProgramBound(GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM))
        }
    }

    fun beginBatch(mc: Minecraft) {
        if (batchOpen) return
        batchOpen = true
        val profiler = mc.profiler
        profiler.push("iris_batch_begin")
        trackers.clear()
        PortalClip.forgetPrograms()
        PortalClip.suppressed = BooleanSupplier {
            IrisCompat.renderingShadowPass() || drawingSky ||
                Iris.getPipelineManager().pipelineNullable?.phase?.name == "SKY"
        }

        val main = mc.mainRenderTarget
        val b = backup ?: TextureTarget(main.width, main.height, true, Minecraft.ON_OSX).also { backup = it }
        if (b.width != main.width || b.height != main.height) b.resize(main.width, main.height, Minecraft.ON_OSX)
        RenderSystem.disableScissor()
        profiler.push("backup_main")
        copy(main, b)
        if (!depthBlitFailed) IrisPlaceholderDepth.restore(main, b) else IrisPlaceholderDepth.discard()
        profiler.pop()

        homeLevel = mc.level
        homePipeline = Iris.getPipelineManager().pipelineNullable
        batch++
        savedCounter = counter().`bp$getCount`()
        savedGbufferModelView.set(CapturedRenderingState.INSTANCE.gbufferModelView)
        savedGbufferProjection.set(CapturedRenderingState.INSTANCE.gbufferProjection)
        savedRenderSystemProjection.set(RenderSystem.getProjectionMatrix())

        val gr = mc.gameRenderer as GameRendererAccessor
        savedRenderHand = gr.`bp$getRenderHand`()
        gr.`bp$setRenderHand`(false)

        profiler.push("history_save_main")
        IrisHistoryGuard.beginBatch(homePipeline)
        profiler.pop()

        profiler.pop()
    }

    fun renderFrame(
        lr: LevelRenderer,
        camera: Camera,
        gameRenderer: GameRenderer,
        deltaTracker: DeltaTracker,
        vPos: Vec3,
        view: Matrix4f,
        projection: Matrix4f,
        exit: PortalPlane?,
        depth: Int,
        key: Long,
        out: TextureTarget,
        showSelf: Boolean,
        cullFar: Float = 0f,
        drawDistance: Float = 0f,
        cullProjection: Matrix4f? = null,
        capsPlane: PortalPlane? = null,
        capsOwner: PortalControllerBlockEntity? = null,
        hideEntities: Boolean,
        hideSelf: Boolean = false,
        restorePlaceholderDepth: Boolean = true,
        anchorShadows: Boolean = false,
        portalRect: IntArray? = null,
    ) {
        check(batchOpen) { "renderFrame outside beginBatch/endBatch" }

        val mc = Minecraft.getInstance()
        val screen = mc.mainRenderTarget
        val profiler = mc.profiler

        profiler.push("iris_frame_d$depth")

        RenderSystem.disableScissor()

        if (out.width != screen.width || out.height != screen.height) {
            out.resize(screen.width, screen.height, Minecraft.ON_OSX)
        }

        IrisPassScissor.beginFrame(portalRect, screen.width, screen.height)

        try {
            val main = mc.mainRenderTarget
            val region = IrisPassScissor.region()

            profiler.push("prepare_pipeline")

            val pipeline = Iris.getPipelineManager()
                .preparePipeline(Iris.getCurrentDimension())

            val k = if (key == 0L) 1L else key

            profiler.popPush("history_restore")

            PortalGpuProfiler.measure(Stage.IRIS_HISTORY) {
                IrisHistoryGuard.enterView(
                    pipeline, k, region, screen.width, screen.height
                )
            }

            profiler.pop()

            inFrame = true
            viewKey = k
            viewDepth = depth
            viewDistance = drawDistance

            IrisShadowReuse.beginFrame(pipeline, view, anchorShadows)

            foreignPipeline = mc.level !== homeLevel
            serial = (serial + 1) and 0xFFFF

            counter().`bp$setCount`(
                (savedCounter + COUNTER_OFFSET + serial) % COUNTER_WRAP
            )

            val cameraAcc = camera as CameraAccessor
            val wasDetached = cameraAcc.`bp$isDetached`()

            cameraAcc.`bp$setDetached`(showSelf || wasDetached)

            try {
                profiler.push("setup")

                main.bindWrite(true)

                PortalGpuProfiler.measure(Stage.IRIS_SETUP) {
                    clearMainTarget()
                }

                IrisPlaceholderDepth.discard()

                RenderSystem.setProjectionMatrix(
                    projection,
                    VertexSorting.DISTANCE_TO_ORIGIN
                )

                CapturedRenderingState.INSTANCE.gbufferModelView = Matrix4f(view)

                @Suppress("UsePropertyAccessSyntax")
                CapturedRenderingState.INSTANCE.setGbufferProjection(
                    Matrix4f(projection)
                )

                PortalClip.begin(view, projection, exit, vPos, depth)

                val cullBase = cullProjection ?: projection

                lr.prepareCullFrustum(
                    vPos,
                    view,
                    if (cullFar > 0f) withCullFar(cullBase, cullFar) else cullBase
                )

                PortalFrameCaps.begin(capsPlane, capsOwner, vPos)

                skipEntities = hideEntities
                skipSelf = hideSelf

                profiler.popPush("render_level")

                PortalGpuProfiler.measure(Stage.IRIS_LEVEL) {
                    val savedHit = mc.hitResult

                    val outlineHit = if (depth == 1 && !mc.options.hideGui) {
                        PortalPick.target
                            ?.takeIf { it.b === capsOwner && it.level === mc.level }
                            ?.inner as? BlockHitResult
                    } else null

                    val drawOutline = outlineHit?.type == HitResult.Type.BLOCK

                    IrisPassScissor.enterLevel()

                    try {
                        if (drawOutline) {
                            mc.hitResult = outlineHit
                        }

                        lr.renderLevel(
                            deltaTracker,
                            drawOutline,
                            camera,
                            gameRenderer,
                            gameRenderer.lightTexture(),
                            view,
                            projection
                        )
                    } finally {
                        mc.hitResult = savedHit
                        IrisPassScissor.exitLevel()
                    }
                }

                profiler.pop()
            } catch (e: Throwable) {
                LOGGER.error("[portal] Iris portal frame failed", e)
                throw e
            } finally {
                skipEntities = false
                skipSelf = false

                PortalFrameCaps.end()

                cameraAcc.`bp$setDetached`(wasDetached)

                PortalClip.end()

                inFrame = false
                viewKey = 0L
                viewDepth = 0
                viewDistance = 0f

                IrisShadowReuse.endFrame()

                foreignPipeline = false
            }

            profiler.push("history_save")

            PortalGpuProfiler.measure(Stage.IRIS_HISTORY) {
                IrisHistoryGuard.leaveView(
                    pipeline, k, region, screen.width, screen.height
                )
            }

            profiler.popPush("copy_out")

            PortalGpuProfiler.measure(Stage.IRIS_COPY_OUT) {
                if (restorePlaceholderDepth) {
                    IrisPlaceholderDepth.restore(main)
                } else {
                    IrisPlaceholderDepth.discard()
                }

                RenderSystem.disableScissor()

                if (region != null &&
                    main.width == out.width &&
                    main.height == out.height
                ) {
                    copy(main, out, region)
                } else {
                    blitScaled(main, out)
                }
            }

            profiler.pop()
        } finally {
            IrisPassScissor.endFrame()
            IrisPlaceholderDepth.discard()
        }

        profiler.pop()
    }

    internal fun closeExitProjection(projection: Matrix4f, exit: PortalPlane, camera: Vec3): Matrix4f {
        if (projection.m23() != -1f || projection.m33() != 0f ||
            projection.m02() != 0f || projection.m12() != 0f) return projection

        val oldNear = projection.m32() / (projection.m22() - 1f)
        val far = projection.m32() / (projection.m22() + 1f)
        val near = (abs(exit.signedDistance(camera)) * 0.2).toFloat().coerceAtLeast(0.001f)

        if (!(near < oldNear && oldNear < far)) return projection

        return withDepthRange(projection, near, far)
    }

    private fun withDepthRange(projection: Matrix4f, near: Float, far: Float): Matrix4f {
        val scale = if (far.isInfinite()) 1f else far / (far - near)
        return Matrix4f(projection).m22(1f - 2f * scale).m32(-2f * near * scale)
    }

    private fun withCullFar(projection: Matrix4f, far: Float): Matrix4f {
        val near = (projection.m32() / (projection.m22() - 1f))
            .takeIf { it.isFinite() && it > 0f && it < far } ?: 0.05f
        val a = -(far + near) / (far - near)
        val b = -2f * far * near / (far - near)
        val m = Matrix4f(projection)

        m.m02(-a * m.m03())
        m.m12(-a * m.m13())
        m.m22(-a * m.m23())
        m.m32(-a * m.m33() + b)

        return m
    }

    fun endBatch(mc: Minecraft) {
        if (!batchOpen) return
        batchOpen = false
        val profiler = mc.profiler
        profiler.push("iris_batch_end")

        profiler.push("restore_main")
        RenderSystem.disableScissor()
        backup?.let { copy(it, mc.mainRenderTarget) }

        profiler.popPush("history_restore_main")
        IrisHistoryGuard.endBatch(homePipeline)
        profiler.popPush("restore_state")

        counter().`bp$setCount`(savedCounter)
        for ([tracker, state] in trackers) tracker.`bp$restore`(state)
        trackers.clear()
        CapturedRenderingState.INSTANCE.gbufferModelView = Matrix4f(savedGbufferModelView)
        @Suppress("UsePropertyAccessSyntax")
        CapturedRenderingState.INSTANCE.setGbufferProjection(Matrix4f(savedGbufferProjection))
        RenderSystem.setProjectionMatrix(Matrix4f(savedRenderSystemProjection), VertexSorting.DISTANCE_TO_ORIGIN)
        (mc.gameRenderer as GameRendererAccessor).`bp$setRenderHand`(savedRenderHand)
        PortalClip.suppressed = null

        Iris.getPipelineManager().preparePipeline(Iris.getCurrentDimension())
        refreshCustomUniforms(homePipeline)

        val camera = mc.gameRenderer.mainCamera
        mc.level?.let {
            @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
            mc.entityRenderDispatcher.prepare(it, camera, mc.crosshairPickEntity)
        }
        mc.mainRenderTarget.bindWrite(true)
        homeLevel = null
        homePipeline = null
        profiler.pop()

        profiler.pop()
    }

    private fun refreshCustomUniforms(pipeline: WorldRenderingPipeline?) {
        if (pipeline !is IrisRenderingPipeline) return
        refreshingCustomUniforms = true
        try {
            pipeline.customUniforms.update()
        } catch (e: Throwable) {
            LOGGER.warn("[portal] could not restore Iris custom uniforms after portal frames", e)
        } finally {
            refreshingCustomUniforms = false
        }
    }

    private fun clearMainTarget() {
        DepthColorStorage.unlockDepthColor()
        // The preceding stencil layer copies its depth with GL_ALWAYS.
        RenderSystem.enableDepthTest()
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
        RenderSystem.depthMask(true)
        RenderSystem.colorMask(true, true, true, true)
        RenderSystem.clearDepth(1.0)
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT or GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX)
    }

    @JvmStatic
    internal fun blitScaled(src: RenderTarget, dst: RenderTarget) {
        if (src.width == dst.width && src.height == dst.height) return copy(src, dst)
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, src.frameBufferId)
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dst.frameBufferId)
        GlStateManager._glBlitFrameBuffer(0, 0, src.width, src.height, 0, 0, dst.width, dst.height, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR)
        if (!depthBlitFailed) {
            var drained = 0
            while (drained++ < 16 && GL11.glGetError() != GL11.GL_NO_ERROR) { /* drain */ }
            GlStateManager._glBlitFrameBuffer(0, 0, src.width, src.height, 0, 0, dst.width, dst.height, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST)
            if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                depthBlitFailed = true
                LOGGER.warn("[portal] scaled Iris depth blit failed; disabling depth-dependent stencil tunnel copies")
            }
        }
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0)
    }

    private data class BlitKey(
        val srcFbo: Int, val dstFbo: Int, val srcDepth: Int, val dstDepth: Int,
        val sw: Int, val sh: Int, val dw: Int, val dh: Int,
    )

    private val verifiedBlits = HashSet<BlitKey>()

    private fun copy(src: RenderTarget, dst: RenderTarget, region: IntArray? = null) {
        val rx0 = region?.get(0) ?: 0
        val ry0 = region?.get(1) ?: 0

        val rx1 = if (region == null) src.width else region[0] + region[2]
        val ry1 = if (region == null) src.height else region[1] + region[3]

        var mask = GL11.GL_COLOR_BUFFER_BIT

        if (!depthBlitFailed) mask = mask or GL11.GL_DEPTH_BUFFER_BIT
        val key = BlitKey(src.frameBufferId, dst.frameBufferId, src.depthTextureId, dst.depthTextureId,
            src.width, src.height, dst.width, dst.height)

        val verify = (mask and GL11.GL_DEPTH_BUFFER_BIT) != 0 && key !in verifiedBlits
        if (verify) {
            var drained = 0
            while (drained++ < 16 && GL11.glGetError() != GL11.GL_NO_ERROR) { /* drain */ }
        }

        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, src.frameBufferId)
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dst.frameBufferId)
        GlStateManager._glBlitFrameBuffer(rx0, ry0, rx1, ry1, rx0, ry0, rx1, ry1, mask, GL11.GL_NEAREST)

        if (verify) {
            if (GL11.glGetError() == GL11.GL_NO_ERROR) {
                if (verifiedBlits.size > 64) verifiedBlits.clear()
                verifiedBlits += key
            } else {
                depthBlitFailed = true
                LOGGER.warn("[portal] depth blit between {} and {} failed; portals will ignore occlusion by the scene", src, dst)
                GlStateManager._glBlitFrameBuffer(rx0, ry0, rx1, ry1, rx0, ry0, rx1, ry1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST)
            }
        }

        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0)
    }
}