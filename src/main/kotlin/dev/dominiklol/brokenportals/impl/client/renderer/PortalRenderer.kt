package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.platform.Lighting
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.*
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.camera.CameraPose
import dev.dominiklol.brokenportals.impl.client.compat.dh.DhPortalLods
import dev.dominiklol.brokenportals.impl.client.compat.flywheel.FlywheelPortals
import dev.dominiklol.brokenportals.impl.client.compat.immptl.ImmPtlViews
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisCompat
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPlaceholderDepth
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames
import dev.dominiklol.brokenportals.impl.client.compat.sable.CrossDimShipRender
import dev.dominiklol.brokenportals.impl.client.compat.sable.SablePortalCulling
import dev.dominiklol.brokenportals.impl.client.compat.simulated.RopeSeamBounds
import dev.dominiklol.brokenportals.impl.client.compat.simulated.StaffPortalRender
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.client.handling.PortalEntityCrossing
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.client.interact.PortalPick
import dev.dominiklol.brokenportals.impl.client.renderer.trace.PortalTracer
import dev.dominiklol.brokenportals.impl.client.terrain.PortalTerrain
import dev.dominiklol.brokenportals.impl.client.terrain.VanillaTerrain
import dev.dominiklol.brokenportals.impl.client.viewing.PortalViewing
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.LevelRendererDestructionAccessor
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.LightTextureAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.LevelRendererAccessor
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.client.Camera
import net.minecraft.client.CloudStatus
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.*
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.client.resources.model.ModelBakery
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.GlobalPos
import net.minecraft.core.SectionPos
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.material.FogType
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape
import net.thebrokenscript.brokencore.api.client.blocks.BlockRenderLayers
import net.thebrokenscript.brokencore.api.platform.PlatformRendering
import net.thebrokenscript.brokencore.impl.compat.immersivePtl.ImmPtlCompat
import org.jetbrains.annotations.ApiStatus
import org.joml.*
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL30
import org.lwjgl.opengl.GL32
import java.util.*
import kotlin.math.*

/**
 * This is the main class for portal rendering system for our portal controller and extender blocks, it's quite a mess, but it works relatively well
 * limitations:
 * - fabulous graphics don't work with this rendering, and probably never will
 */

@Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
@ApiStatus.Internal
object PortalRenderer {
    @JvmField
    var debugStage = 4

    @JvmField
    var logStats = false

    private var depthLimit = 0

    private var insideImmPtl = false

    private var immPtlStencil = false

    @JvmField
    var maxDepthVanilla = 26

    @JvmField
    var minPortalPixels = 16

    val maxDepth: Int
        get() {
            val d = if (depthLimit > 0) min(maxDepthVanilla, depthLimit) else maxDepthVanilla
            return if (irisMode) min(d, IrisCompat.maxDepthWithShaders) else d
        }


    private val portalEntityBuffers by lazy { RenderBuffers(1).bufferSource() }

    private inline fun drawPortalEntityBatches(draw: (MultiBufferSource.BufferSource) -> Unit) {
        val buffers = portalEntityBuffers
        try {
            draw(buffers)
        } finally {
            buffers.endBatch()
        }
    }

    internal var irisMode = false

    internal var irisCullProjection: Matrix4f? = null

    @JvmRecord
    private data class PendingIris(
        val lr: LevelRenderer,
        val deltaTracker: DeltaTracker,
        val camera: Camera,
        val gameRenderer: GameRenderer,
        val view: Matrix4f,
        val projection: Matrix4f,
        val jobs: List<Job>?,
        val placeholderJobs: Set<Job>?,
    )

    private var pendingIris: PendingIris? = null
    private var irisPlaceholderPlanes: List<PortalPlane>? = null
    private var pendingOcclusionView: View? = null

    @JvmField
    var maxTopPasses = 24

    @JvmField
    var portalClouds = true

    @JvmField
    var realRecursionDepth = 3

    @JvmField
    var maxNestedPasses = 42

    @JvmField
    var maxPriorityPasses = 24

    @JvmField
    var priorityRayLength = 64.0

    @JvmField
    var objectsMaxDepth = 3

    @JvmField
    var clipCaps = true

    @JvmField
    var deepTunnelObjects = true

    @JvmField
    var maxViewDistance = -1.0

    @JvmField
    var debugSkips = false

    @JvmField
    var debugNestedMagenta = false

    @JvmField
    var copyRecursion = true

    @JvmField
    var profilePortalGpu = false

    // Distant Horizons compatibility
    @JvmField
    var portalLods = true

    @JvmField
    var crossDimDepth = 3

    @JvmField
    var crossDimDepthIris = 3

    internal const val ON_PLANE_EPSILON = 1e-4
    private const val PRIORITY_MIN_PIXELS = 2

    @JvmField
    var occlusionCheck = true

    private const val BLOCK_ENTITY_RADIUS = 64.0

    internal const val SELF_HIDE_RADIUS = 2.5

    private const val SCREEN_CLIP = 1.01f

    internal const val PORTAL_DEPTH_BIAS = 5e-7f
    internal const val PORTAL_NDC_DEPTH_BIAS = PORTAL_DEPTH_BIAS * 2f
    private const val WALL_PLANE_EPS = 1e-5
    private const val WALL_DEPTH_OUTSET = 1.0 / 512.0
    private const val WALL_BACKED_OUTSET = 1.0 / 128.0
    // The outset can cover a strip of things that touch the portal, so it stays small. Right at the plane, a share of the
    // distance is less than the depth rounding, and the wall behind the portal would show, so there is a minimum.
    private const val WALL_OUTSET_MIN = 1.0 / 1024.0
    private const val WALL_OUTSET_PER_BLOCK = 1.0 / 4096.0
    private const val WALL_DEPTH_NDC_MARGIN = 2e-7
    private const val WALL_DEPTH_MAX_MARGIN = 1e-6
    private const val WALL_DEPTH_SLOPE_PIXELS = 0.125

    private const val OBLIQUE_FAR_SCALE = 16f
    private const val NDC_MARGIN = 0.03f
    private const val FOG_SAMPLE_INSET = 0.1
    private const val FOG_SAMPLE_MARGIN = 0.25
    private const val FOG_SAMPLE_MAX_SIDE = 16.0
    private const val IRIS_KEEP_FRAME = 0.7

    private val LOGGER = LogUtils.getLogger()

    private var active = false

    private var priorityLeft = 0

    fun isRenderingPortal(): Boolean = active

    internal val mainViewInverse = Matrix3f()
    internal val viewerRotation = Matrix3f()

    internal fun viewerRotation(): Matrix3fc = viewerRotation
    internal fun mainViewInverse(): Matrix3fc = mainViewInverse

    private var virtualCamera: Camera? = null

    private val jobCollector = PortalJobCollector()

    private val targets = ArrayList<TextureTarget>()
    internal var skyTarget: TextureTarget? = null
    internal var skyFrame = -1
    internal var frame = 0
    internal var passes = 0
    private var topPasses = 0
    private var nestedLeft = 0
    internal var deepest = 0

    @JvmStatic
    fun captureSky() {
        if (ImmPtlCompat.isRenderingPortal()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        if (Minecraft.useShaderTransparency() || ClientPortalRegistry.snapshot(level).isEmpty()) return
        if (IrisCompat.shaderPackActive()) return

        val main = mc.mainRenderTarget
        val sky = skyTarget ?: TextureTarget(main.width, main.height, false, Minecraft.ON_OSX).also { skyTarget = it }
        if (sky.width != main.width || sky.height != main.height) sky.resize(main.width, main.height, Minecraft.ON_OSX)

        blitColor(main, sky)
        main.bindWrite(false)
        skyFrame = frame + 1
    }

    private fun copySkyInto(dst: RenderTarget) {
        val sky = skyTarget ?: return
        if (skyFrame != frame || sky.width != dst.width || sky.height != dst.height) return
        blitColor(sky, dst)
    }

    private fun blitColor(src: RenderTarget, dst: RenderTarget) {
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, src.frameBufferId)
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dst.frameBufferId)
        GlStateManager._glBlitFrameBuffer(
            0, 0, src.width, src.height, 0, 0, dst.width, dst.height, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST
        )
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0)
    }

    private var recoveryFrames = 0

    @JvmStatic
    fun beforeMainTerrain(lr: LevelRenderer, camera: Camera, view: Matrix4f, projection: Matrix4f) {
        if (!active && !ImmPtlCompat.isRenderingPortal() && !IrisCompat.renderingShadowPass()) {
            PortalGeometryInterpolation.prepareMain(lr, camera.position)
        }
        if (PortalTeleport.clientTeleported) {
            PortalOcclusionQueries.invalidateAll()
            PortalTeleport.clientTeleported = false
            lr.needsUpdate()
            recoveryFrames = 20
        }
        if (recoveryFrames <= 0) return
        recoveryFrames--

        if (PortalTerrain.active !== VanillaTerrain) return

        val level = Minecraft.getInstance().level ?: return
        val cam = camera.position
        val frustum = Frustum(view, projection).also { it.prepare(cam.x, cam.y, cam.z) }
        VanillaTerrain.fillMissing(lr, level, cam, frustum)
    }

    class Job(
        val a: PortalControllerBlockEntity? = null,
        val b: PortalControllerBlockEntity,
        val planeA: PortalPlane,
        val planeB: PortalPlane,
        val transform: PortalTransform,
        val world: ClientDimensions.World? = null,
        val priority: Boolean = false,
        val mirror: Boolean = false,
    ) {
        internal var projectedIn: View? = null
        internal var projectedFace: ProjectedFace? = null
    }

    class View(
        val pos: Vec3,
        val view: Matrix4f,
        val projection: Matrix4f,
        val target: RenderTarget,
        val depth: Int,
        val scissor: IntArray?,
        val cull: Frustum,
        val exit: PortalControllerBlockEntity?,
        val unrotated: Boolean,
        val exitPlane: PortalPlane? = null,
        internal val via: Job? = null,
        internal var fog: Fog? = null,
        internal val scale: Float = 1f,
        internal val foreign: Int = 0,
    ) {
        internal var deepView = false
        internal var jobs: List<Job>? = null
        internal val traced = ArrayList<Job>()
        internal var occlusionPath: PortalOcclusionQueries.Path? = null
        internal var occlusionIris = false
        internal var occlusionEnabled = true
        internal val occlusionRequests = ArrayList<PortalOcclusionQueries.Request>()
    }

    class Fog(val start: Float, val end: Float, val shape: Int, val color: FloatArray, val recursive: Boolean = false) {
        companion object {
            fun capture() = Fog(
                RenderSystem.getShaderFogStart(),
                RenderSystem.getShaderFogEnd(),
                RenderSystem.getShaderFogShape().index,
                RenderSystem.getShaderFogColor().copyOf()
            )
        }
    }

    @JvmField
    var portalFog = true

    class SeeThrough(val solidWithin: Float = 32f, val hiddenBeyond: Float = 64f) {
        init { require(solidWithin in 0f..<hiddenBeyond) }
    }

    @JvmField
    val seeThrough: MutableMap<ResourceKey<Level>, SeeThrough> = java.util.concurrent.ConcurrentHashMap()

    private fun seeThroughOf(job: Job): SeeThrough? {
        if (irisMode || job.world == null) return null
        val entry = job.a ?: return null
        if (!entry.isInfinite) return null
        return entry.level?.dimension()?.let { seeThrough[it] }
    }

    private var lastTerrainFog: Fog? = null

    class Ctx(
        val mc: Minecraft,
        val level: ClientLevel,
        val lr: LevelRenderer,
        val acc: LevelRendererAccessor,
        val terrain: PortalTerrain,
        val deltaTracker: DeltaTracker,
        val camera: Camera,
        val gameRenderer: GameRenderer,
        val baseProjection: Matrix4f,
        val partial: Float,
        val world: ClientDimensions.World? = null
    ) {
        fun withBaseProjection(p: Matrix4f) =
            Ctx(mc, level, lr, acc, terrain, deltaTracker, camera, gameRenderer, p, partial, world)

        fun inWorld(w: ClientDimensions.World) =
            Ctx(
                mc, w.level, w.renderer, w.renderer as LevelRendererAccessor, terrain, deltaTracker, camera,
                gameRenderer, baseProjection, partial, w
            )
    }

    @JvmStatic
    fun render(
        lr: LevelRenderer,
        deltaTracker: DeltaTracker,
        camera: Camera,
        gameRenderer: GameRenderer,
        view: Matrix4f,
        projection: Matrix4f
    ) {
        CrossDimShipRender.frame()
        if (active || IrisCompat.renderingShadowPass()) return
        val nested = ImmPtlCompat.isRenderingPortal()
        if (!nested) {
            PortalViewing.frame(camera, view, projection)
            Minecraft.getInstance().level?.let {
                PortalOcclusionQueries.beginFrame(it, occlusionCheck && debugStage >= 3 && !Minecraft.useShaderTransparency())
            }
        }

        if (!nested && IrisCompat.shaderPackActive()) {
            if (!IrisPortalFrames.isInFrame()) {
                IrisPlaceholderDepth.discard()
                val mc = Minecraft.getInstance()
                val level = mc.level

                val jobs = if (level != null && !Minecraft.useShaderTransparency()) {
                    val rootPairs = pairs(level)

                    if (rootPairs.isEmpty()) emptyList() else {
                        PortalTerrain.active.captureMainView(lr)
                        val pos = camera.position
                        val frustum = Frustum(view, projection).also { it.prepare(pos.x, pos.y, pos.z) }
                        val root = View(pos, view, projection, mc.mainRenderTarget, 0, null, frustum, null, true)
                        root.occlusionIris = true
                        root.occlusionEnabled = IrisPlaceholderDepth.hasSceneDepth(mc.mainRenderTarget)

                        jobCollector.collectJobs(level, root, cameraYaw = camera.yRot, mainRenderer = lr).also {
                            PortalOcclusionQueries.submit(root, mc.mainRenderTarget)
                        }
                    }
                } else null

                var placeholderJobs: Set<Job>? = null
                val chosen = if (jobs == null || level == null) emptyList() else chooseIrisRoots(level, camera.position, jobs)

                if (jobs != null && IrisCompat.portalPlaceholders) {
                    val drawn = drawIrisPlaceholders(view, camera.position, null, chosen.filter { it.a?.apertureMask == null }.map { it.planeA })
                    placeholderJobs = identitySet<Job>().also { set ->
                        for (job in chosen) if (drawn.any { it === job.planeA }) set += job
                    }
                }

                pendingIris = PendingIris(lr, deltaTracker, camera, gameRenderer, Matrix4f(view), Matrix4f(projection),
                    jobs, placeholderJobs)
            }
            return
        }

        if (!nested) IrisPlaceholderDepth.clear()
        renderPass(lr, deltaTracker, camera, gameRenderer, view, projection, nested, iris = false)
    }

    private var irisRealRoots: Set<Long> = emptySet()
    private var irisTracedRoots: Set<Job> = emptySet()

    private fun chooseIrisRoots(level: ClientLevel, eye: Vec3, jobs: List<Job>): List<Job> {
        val limit = min(maxTopPasses, IrisCompat.maxFramesPerView)
        val traceable = identitySet<Job>()
        jobs.filterTo(traceable) { PortalTracer.readyAtRoot(level, eye, it) }

        val real = identitySet<Job>()
        jobs.sortedBy {
            sqrt(it.planeA.quadBox.distanceToSqr(eye)) * if (portalKey(it.a) in irisRealRoots) IRIS_KEEP_FRAME else 1.0
        }.take(limit).filterTo(real) { it in traceable }
        val others = jobs.filterIndexed { i, job -> job !in traceable && (job.priority || i < limit) }

        irisRealRoots = (real + others).mapTo(HashSet()) { portalKey(it.a) }
        irisTracedRoots = identitySet<Job>().also { set -> traceable.filterTo(set) { it !in real } }
        return jobs.filter { it in traceable || it in others }
    }

    private fun renderPass(
        lr: LevelRenderer,
        deltaTracker: DeltaTracker,
        camera: Camera,
        gameRenderer: GameRenderer,
        view: Matrix4f,
        projection: Matrix4f,
        nested: Boolean,
        iris: Boolean,
        irisJobs: List<Job>? = null,
        placeholderJobs: Set<Job>? = null,
    ) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        if (Minecraft.useShaderTransparency()) return

        irisMode = iris
        frame++
        if (!nested) {
            PortalGpuProfiler.beginFrame(frame, profilePortalGpu)
        }
        if (!nested) PortalTracer.beginFrame(level)
        passes = 0
        topPasses = 0
        nestedLeft = 0
        priorityLeft = maxPriorityPasses
        deepest = 0
        val terrain = PortalTerrain.active
        terrain.beginFrame()

        ClientDimensions.homeView()
        jobCollector.prunePairCaches(level)

        fun finishEmptyView() {
            if (iris) IrisPlaceholderDepth.discard()
            if (!nested) PortalGpuProfiler.endFrame()
            irisMode = false
        }

        val rootPairs = if (irisJobs == null) pairs(level) else emptyList()
        if (irisJobs?.isEmpty() ?: rootPairs.isEmpty()) {
            finishEmptyView()
            return
        }

        if (!nested && irisJobs == null) terrain.captureMainView(lr)
        val cam = camera.position
        val frustum = Frustum(view, projection).also { it.prepare(cam.x, cam.y, cam.z) }

        if (!nested) {
            frameFog = Fog.capture()
            frameEye = cam
        }
        val root = View(cam, view, projection, mc.mainRenderTarget, 0, null, frustum, null, true, fog = Fog.capture())
        root.occlusionIris = iris
        root.occlusionEnabled = !nested && !iris
        mc.profiler.push("tbs_portal_collect")
        val rootJobs = irisJobs ?: jobCollector.collectJobs(level, root, cameraYaw = camera.yRot, mainRenderer = lr.takeUnless { nested })
        mc.profiler.pop()
        if (irisJobs == null) PortalOcclusionQueries.submit(root, mc.mainRenderTarget)
        if (rootJobs.isEmpty()) {
            finishEmptyView()
            return
        }

        mainViewInverse.set(view).invert()
        SablePortalCulling.saveMain(level, cam, frustum)

        if (!iris) DhPortalLods.beforePortals(mc)

        val ctx = Ctx(
            mc,
            level,
            lr,
            lr as LevelRendererAccessor,
            terrain,
            deltaTracker,
            camera,
            gameRenderer,
            projection,
            deltaTracker.getGameTimeDeltaPartialTick(false)
        )

        val clip0 = nested && GL11.glIsEnabled(GL30.GL_CLIP_DISTANCE0)
        if (clip0) GL11.glDisable(GL30.GL_CLIP_DISTANCE0)
        if (nested) depthLimit = 1
        insideImmPtl = nested
        immPtlStencil = nested && GL11.glIsEnabled(GL11.GL_STENCIL_TEST)

        val fogStart = RenderSystem.getShaderFogStart()
        val fogEnd = RenderSystem.getShaderFogEnd()
        val fogShape = RenderSystem.getShaderFogShape()
        val fogColor = RenderSystem.getShaderFogColor().copyOf()

        val modelView = RenderSystem.getModelViewStack()
        modelView.pushMatrix()
        active = true
        ImmPtlViews.suspendCulling()
        mc.profiler.push("tbs_portals")
        val gpuTotal = if (!nested) PortalGpuProfiler.begin(PortalGpuProfiler.Stage.TOTAL) else -1
        try {
            if (iris) {
                IrisPortalFrames.beginBatch(mc)
                if (!nested) PortalTracer.captureObjects(ctx)
                val irisRoot = View(
                    cam, view, projection, IrisPortalFrames.compositeTarget(), 0, null, frustum, null, true,
                    fog = null
                )
                irisRoot.occlusionIris = true
                renderView(ctx, irisRoot, rootJobs, placeholderJobs)
            } else {
                if (!nested) PortalTracer.captureObjects(ctx)
                renderView(ctx, root, rootJobs)
            }
        } finally {
            if (iris) IrisPortalFrames.endBatch(mc)
            if (!nested) { PortalGpuProfiler.end(gpuTotal); PortalGpuProfiler.endFrame() }
            SablePortalCulling.endPortals()
            irisMode = false
            mc.profiler.pop()
            active = false
            ImmPtlViews.resumeCulling()
            depthLimit = 0
            insideImmPtl = false
            if (immPtlStencil) GL11.glEnable(GL11.GL_STENCIL_TEST)
            immPtlStencil = false
            if (clip0) GL11.glEnable(GL30.GL_CLIP_DISTANCE0)

            RenderSystem.disableScissor()
            mc.mainRenderTarget.bindWrite(true)

            RenderSystem.colorMask(true, true, true, true)
            RenderSystem.depthMask(true)
            RenderSystem.depthFunc(GL11.GL_LEQUAL)
            RenderSystem.enableDepthTest()
            RenderSystem.disablePolygonOffset()
            RenderSystem.enableCull()
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
            setProjection(projection)

            setupFogColor(ctx)
            RenderSystem.setShaderFogStart(fogStart)
            RenderSystem.setShaderFogEnd(fogEnd)
            RenderSystem.setShaderFogShape(fogShape)
            RenderSystem.setShaderFogColor(fogColor[0], fogColor[1], fogColor[2], fogColor[3])

            modelView.popMatrix()
            RenderSystem.applyModelViewMatrix()

            @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
            mc.blockEntityRenderDispatcher.prepare(level, camera, mc.hitResult)
        }

        if (logStats && frame % 80 == 0) {
            LOGGER.info("[portal] passes={} top={} deepest={} {}", passes, topPasses, deepest, terrain.stats())
        }
    }

    @JvmStatic
    fun invalidatePairs() = jobCollector.invalidatePairs()

    internal fun controllerChanged(portal: PortalControllerBlockEntity) = jobCollector.controllerChanged(portal)

    internal fun routeChanged(master: GlobalPos) = jobCollector.routeChanged(master)

    internal fun dimensionChanged(dimension: ResourceKey<Level>) = jobCollector.dimensionChanged(dimension)

    internal fun chunkChanged(level: ClientLevel, x: Int, z: Int) = jobCollector.chunkChanged(level, x, z)

    internal fun pairs(level: ClientLevel) = jobCollector.pairs(level)

    internal fun shadowPairs(level: ClientLevel) = jobCollector.pairs(level).filterNot { it.mirror }

    @JvmField
    var maxVisibilityChecks = 48

    @Deprecated("GPU query scheduling uses maxVisibilityChecks")
    @JvmField
    var staleVisibilityChecks = 8

    @JvmField
    var nearKeepDistance = 4.0

    @Deprecated("GPU occlusion checks the whole aperture")
    @JvmField
    var clusterKeepDistance = 6.0

    private fun leadsBack(view: View, job: Job) = samePortal(job.b, view.exit)

    internal fun samePortal(a: PortalControllerBlockEntity, b: PortalControllerBlockEntity?): Boolean =
        b != null && (a === b || (a.level === b.level && a.blockPos == b.blockPos))

    private fun copyable(view: View, job: Job) = copyRecursion && job.world == null &&
        !job.mirror && view.via?.mirror != true && view.view.determinant3x3() > 0f && leadsBack(view, job)

    private fun isForeign(ctx: Ctx) = ctx.world != null && !ctx.world.isHome

    private fun shouldRenderRealRecursion(view: View): Boolean {
        val next = view.depth + 1
        return next <= if (irisMode) min(realRecursionDepth, IrisCompat.realRecursionDepth) else realRecursionDepth
    }

    private val placeholderBuffer by lazy { MultiBufferSource.immediate(ByteBufferBuilder(16 * 1024)) }

    private val placeholderSprite: TextureAtlasSprite by lazy {
        Minecraft.getInstance().modelManager.getAtlas(InventoryMenu.BLOCK_ATLAS)
            .getSprite(ResourceLocation.withDefaultNamespace("block/black_concrete"))
    }

    // HACK!: we add a placeholder plane with texture, to block evil post-processing from shaders
    // (hopefully it works correctly)
    // send help

    @JvmStatic
    @JvmOverloads
    fun drawIrisPlaceholders(view: Matrix4f, cam: Vec3, skip: PortalControllerBlockEntity?,
                             planes: List<PortalPlane>? = irisPlaceholderPlanes): List<PortalPlane> {
        if (IrisPortalFrames.isInFrame()) {
            val current = pendingOcclusionView
            val target = Minecraft.getInstance().mainRenderTarget
            if (current != null && IrisPlaceholderDepth.hasSceneDepth(target)) {
                PortalOcclusionQueries.submit(current, target)
            }
        }
        if (!IrisCompat.portalPlaceholders) {
            IrisPlaceholderDepth.clear()
            return emptyList()
        }

        if ((IrisPortalFrames.isInFrame() && IrisPortalFrames.currentDepth() >= maxDepth)) return emptyList()

        if (planes == null && IrisPortalFrames.isInFrame()) return emptyList()
        if (planes != null && planes.isEmpty()) return emptyList()
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return emptyList()
        val maxDist = mc.options.renderDistance().get() * 16.0
        val projection = RenderSystem.getProjectionMatrix()

        val maxSq = maxDist * maxDist
        val frustum = Frustum(view, projection).also { it.prepare(cam.x, cam.y, cam.z) }

        val candidates = planes ?: pairs(level).mapNotNull { p ->
            if (p.a.apertureMask != null || p.a.isRemoved || !p.a.shouldRender || samePortal(p.a, skip)) return@mapNotNull null
            val box = p.cullBox
            if (box.distanceToSqr(cam) > maxSq || !frustum.isVisible(box) || !p.accepts(cam)) null
            else jobCollector.localPlane(p.planeA, cam)
        }

        val visible = ArrayList<PortalPlane>()

        var left = 1f
        var bottom = 1f
        var right = -1f
        var top = -1f

        for (plane in candidates) {
            if (plane.quadBox.distanceToSqr(cam) > maxSq || abs(plane.signedDistance(cam)) < ON_PLANE_EPSILON) continue
            val polygon = projectQuad(plane.corners, cam, view, projection, nearPlaneClip = false) ?: continue
            visible += plane
            for (p in polygon) {
                left = minOf(left, p.x)
                right = maxOf(right, p.x)
                bottom = minOf(bottom, p.y)
                top = maxOf(top, p.y)
            }
        }

        if (visible.isEmpty()) return emptyList()
        val target = mc.mainRenderTarget
        val bufs = placeholderBuffer
        val type = Sheets.solidBlockSheet()
        val mv = RenderSystem.getModelViewStack()
        mv.pushMatrix()
        mv.identity()
        mv.mul(view)
        RenderSystem.applyModelViewMatrix()
        try {
            if (!IrisPlaceholderDepth.begin(target, left, bottom, right, top)) return emptyList()
            val vc = bufs.getBuffer(type)
            val s = placeholderSprite
            for (plane in visible) {
                val c = plane.corners
                val side = if (plane.signedDistance(cam) > 0.0) 1 else -1
                val n = plane.normal.scale(side.toDouble())
                val forward = (side > 0) != (plane.axis == Direction.Axis.Y)
                val order = if (forward) intArrayOf(0, 1, 2, 3) else intArrayOf(3, 2, 1, 0)
                for (k in order) {
                    val v = c[k]
                    vc.addVertex(
                        (v.x - cam.x).toFloat(), (v.y - cam.y).toFloat(), (v.z - cam.z).toFloat(), -1,
                        if (k == 1 || k == 2) s.u1 else s.u0, if (k >= 2) s.v1 else s.v0,
                        OverlayTexture.NO_OVERLAY, LightTexture.FULL_BRIGHT,
                        n.x.toFloat(), n.y.toFloat(), n.z.toFloat(),
                    )
                }
            }
            bufs.endBatch()
            IrisPlaceholderDepth.end(target)
            return visible
        } finally {
            mv.popMatrix()
            RenderSystem.applyModelViewMatrix()
        }
    }

    private fun <T> identitySet(): MutableSet<T> = Collections.newSetFromMap(IdentityHashMap())

    private fun irisRenderedJobs(ctx: Ctx, view: View, jobs: List<Job>): Set<Job> {
        val out = identitySet<Job>()
        var left = nestedLeft
        var priority = priorityLeft
        var frames = 0
        for (job in jobs) {
            if (PortalTracer.ready(ctx, view, job)) {
                if (projectFace(view, job, anySize = true) != null) out += job
                continue
            }
            val canCopy = view.depth >= 1 && copyable(view, job)
            if (left <= 0 && !canCopy && !(job.priority && priority > 0)) continue
            val realLevel = canCopy && shouldRenderRealRecursion(view)

            if (canCopy && !realLevel) {
                out += job
                continue
            }

            if (frames >= IrisCompat.maxFramesPerView && !job.priority) continue
            frames++
            if (projectFace(view, job) == null) continue
            out += job
            if (!realLevel) { if (left <= 0) priority-- else left-- }
        }
        return out
    }

    private fun renderView(ctx: Ctx, view: View, precollected: List<Job>? = null, placeholderJobs: Set<Job>? = null) {
        deepest = max(deepest, view.depth)
        val jobs = precollected ?: jobCollector.collectJobs(ctx.level, view)

        var pool = maxNestedPasses
        var allotted = 0
        var irisFrames = 0

        for ([index, job] in jobs.withIndex()) {
            val fade = seeThroughOf(job)
            if (fade != null && abs(job.planeA.signedDistance(view.pos)) >= fade.hiddenBeyond) continue

            if (view.traced.any { it === job }) continue
            if (PortalTracer.wants(ctx, view, job) || (irisMode && view.depth == 0 && job in irisTracedRoots)) {
                val drawn = PortalGpuProfiler.measure(PortalGpuProfiler.Stage.TRACED) { PortalTracer.draw(ctx, view, job) }
                if (drawn) continue
            }

            val sure = placeholderJobs != null && job in placeholderJobs
            val canCopy = view.depth >= 1 && copyable(view, job)
            if (view.depth == 0) {
                pool -= allotted - nestedLeft

                val topLimit = maxTopPasses
                val remainingTop = max(1, min(jobs.size, topLimit) - topPasses)
                allotted = max(1, pool / remainingTop)
                nestedLeft = allotted
                if (topPasses >= topLimit && !job.priority && !sure) {
                    if (jobCollector.logSkipsThisFrame) LOGGER.info("[portal] job to {} skipped: maxTopPasses", job.b.blockPos)
                    return
                }
            } else {
                if (nestedLeft <= 0 && !canCopy && !(job.priority && priorityLeft > 0) && !sure) {
                    if (jobCollector.logSkipsThisFrame) LOGGER.info(
                        "[portal] job to {} at depth {} skipped: nested budget used up",
                        job.b.blockPos,
                        view.depth
                    )
                    continue
                }
            }

            val realLevel = canCopy && shouldRenderRealRecursion(view)
            if (canCopy && !realLevel) {
                if (drawRepeatedTerrain(ctx, view, job)) continue
                if (nestedLeft <= 0 && !(job.priority && priorityLeft > 0) && (!sure || repeatedFogTail)) {
                    fillOpening(ctx, view, job)
                    continue
                }
            }

            if (irisMode) {
                if (irisFrames >= IrisCompat.maxFramesPerView && !job.priority && !sure) {
                    if (jobCollector.logSkipsThisFrame) LOGGER.info("[portal] job to {} skipped: Iris frame budget", job.b.blockPos)
                    continue
                }
                irisFrames++
            }

            val face = projectFace(view, job)
            if (face == null) {
                // Too small for a view of its own, which would leave a hole at the end of the recursion.
                if (canCopy && job.a?.noFog == true) fillOpening(ctx, view, job, anySize = true)
                continue
            }
            var held = 0
            if (view.depth >= 1) {
                val remaining = jobs.size - index
                val share = max(1, nestedLeft / remaining)
                held = max(0, nestedLeft - share)
                nestedLeft = min(nestedLeft, share)
            }

            try {
                val vPos = job.transform.point(view.pos)
                val reflectedView = job.transform.viewMatrix(view.view)
                val flip = if (job.mirror) Matrix4f().scaling(-1f, 1f, 1f) else null
                val vView = if (flip == null) reflectedView else Matrix4f(flip).mul(reflectedView)
                val renderCtx = if (flip == null) ctx else
                    ctx.withBaseProjection(Matrix4f(flip).mul(ctx.baseProjection).mul(flip))

                val base = renderCtx.baseProjection

                val exitClip = if (debugStage >= 3) {
                    obliqueProjection(withFarScaled(renderCtx.baseProjection), vView, job.planeB, vPos)
                } else base
                if (exitClip == null && !irisMode) {
                    if (jobCollector.logSkipsThisFrame) LOGGER.info(
                        "[portal] job to {} at depth {}: exit clip plane could not be projected",
                        job.b.blockPos,
                        view.depth
                    )
                    continue
                }
                val oblique = exitClip ?: base

                val world = job.world
                if (world == null) {
                    prepareAndFace(renderCtx, view, job, vPos, vView, oblique, base, face, realLevel = realLevel)
                } else {
                    ctx.mc.profiler.push("tbs_portal_crossdim")

                    world.back = job.a?.let { job.b.transformTo(it) }

                    ClientDimensions.renderWithin(world, ctx.partial) {
                        refreshLightmap(ctx)
                        if (!world.isHome) {
                            ClientDimensions.drive(world, frame, vPos, ctx.terrain)
                            CrossDimShipRender.compileShips(world.level, ctx.camera)
                        }
                        prepareAndFace(renderCtx.inWorld(world), view, job, vPos, vView, oblique, base, face, realLevel = realLevel)
                    }
                    refreshLightmap(ctx)

                    setupFogColor(ctx)
                    ctx.mc.profiler.pop()
                }
            } finally {
                nestedLeft += held
            }
        }
    }

    private fun fogSamplePos(level: ClientLevel, job: Job, vPos: Vec3): Vec3 {
        val plane = job.planeB
        val box = plane.box
        val inward = plane.normal.scale(if (plane.signedDistance(vPos) > 0.0) -FOG_SAMPLE_INSET else FOG_SAMPLE_INSET)

        var near = plane.toLocal(vPos)
        for (axis in Direction.Axis.entries) {
            val margin = min(FOG_SAMPLE_MARGIN, (box.max(axis) - box.min(axis)) / 4)
            near = near.with(axis, if (axis == plane.axis) plane.center.get(axis)
                else near.get(axis).coerceIn(box.min(axis) + margin, box.max(axis) - margin))
        }
        near = plane.toWorld(near)
        val sample = near.add(inward)

        val large = Direction.Axis.entries.any { it != plane.axis && box.max(it) - box.min(it) > FOG_SAMPLE_MAX_SIDE }
        if (large || !inFluid(level, sample)) return sample

        var middle = plane.center
        if (!plane.oriented && plane.axis != Direction.Axis.Y) middle = middle.with(Direction.Axis.Y, near.y)
        return middle.add(inward).takeIf { !inFluid(level, it) } ?: sample
    }

    private fun inFluid(level: ClientLevel, p: Vec3): Boolean {
        val pos = BlockPos.containing(p)
        val fluid = level.getFluidState(pos)
        return !fluid.isEmpty && p.y < pos.y + fluid.getHeight(level, pos)
    }

    private fun setupFogColor(ctx: Ctx) {
        FogRenderer.setupColor(
            ctx.camera, ctx.partial, ctx.level, ctx.mc.options.renderDistance().get(),
            ctx.gameRenderer.getDarkenWorldAmount(ctx.partial)
        )
        FogRenderer.levelFogColor()
    }

    private fun sameColor(a: FloatArray, b: FloatArray) = (0..2).all { abs(a[it] - b[it]) < 2f / 255f }

    private fun refreshLightmap(ctx: Ctx) {
        val lt = ctx.mc.gameRenderer.lightTexture()
        DhPortalLods.refreshingLightmap {
            (lt as LightTextureAccessor).`bp$setUpdateLightTexture`(true)
            lt.updateLightTexture(ctx.partial)
        }
    }

    @JvmRecord
    internal data class ProjectedFace(val polygon: List<Vector3f>, val pixelBounds: IntArray?) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as ProjectedFace

            if (polygon != other.polygon) return false
            if (!pixelBounds.contentEquals(other.pixelBounds)) return false

            return true
        }

        override fun hashCode(): Int {
            var result = polygon.hashCode()
            result = 31 * result + (pixelBounds?.contentHashCode() ?: 0)
            return result
        }
    }

    internal fun projectFace(view: View, job: Job, anySize: Boolean = false): ProjectedFace? {

        if (job.projectedIn === view) {
            job.projectedFace?.let { face ->
                if (debugStage <= 1) return ProjectedFace(face.polygon, null)
                return if (anySize) face else checkFaceSize(view, job, face)
            }
        }

        val corners = jobCollector.clipBeyondExit(job.planeA.corners, view)
        if (corners.size < 3) return null
        val logSkip = jobCollector.logSkipsThisFrame
        val poly = projectQuad(corners, view.pos, view.view, view.projection, nearPlaneClip = view.depth > 0)
        if (poly == null) {
            if (logSkip) LOGGER.info("[portal] job to {} at depth {} skipped: quad clipped away", job.b.blockPos, view.depth)
            return null
        }

        if (debugStage <= 1) return ProjectedFace(poly, null)

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE

        for (v in poly) {
            minX = min(minX, v.x); maxX = max(maxX, v.x)
            minY = min(minY, v.y); maxY = max(maxY, v.y)
        }

        val main = view.target
        val w = main.width
        val h = main.height
        var sx = max(0, floor((minX * 0.5f + 0.5f) * w).toInt() - 2)
        var sy = max(0, floor((minY * 0.5f + 0.5f) * h).toInt() - 2)
        var ex = min(w, ceil((maxX * 0.5f + 0.5f) * w).toInt() + 2)
        var ey = min(h, ceil((maxY * 0.5f + 0.5f) * h).toInt() + 2)

        view.scissor?.let { p ->
            sx = max(sx, p[0]); sy = max(sy, p[1])
            ex = min(ex, p[0] + p[2]); ey = min(ey, p[1] + p[3])
        }
        if (ex <= sx || ey <= sy) {
            if (logSkip) LOGGER.info("[portal] job to {} at depth {} skipped: empty screen rect", job.b.blockPos, view.depth)
            return null
        }

        val face = ProjectedFace(poly, intArrayOf(sx, sy, ex, ey))
        return if (anySize) face else checkFaceSize(view, job, face)
    }

    private fun checkFaceSize(view: View, job: Job, face: ProjectedFace): ProjectedFace? {
        val bounds = checkNotNull(face.pixelBounds)
        val wPx = bounds[2] - bounds[0]
        val hPx = bounds[3] - bounds[1]
        val minPx = if (job.priority) PRIORITY_MIN_PIXELS else minPortalPixels
        if (view.depth > 0 && (max(wPx, hPx) < minPx || wPx * hPx < minPx * minPx / 2)) {
            if (jobCollector.logSkipsThisFrame) {
                LOGGER.info(
                    "[portal] job to {} at depth {} skipped: under {} px ({}x{})",
                    job.b.blockPos, view.depth, minPx, wPx, hPx
                )
            }
            return null
        }
        return face
    }

    private fun prepareAndFace(
        ctx: Ctx, view: View, job: Job, vPos: Vec3, vView: Matrix4f, oblique: Matrix4f, base: Matrix4f,
        face: ProjectedFace, realLevel: Boolean = false,
    ): Boolean {
        val bounds = face.pixelBounds
        if (bounds == null) {
            passes++
            if (view.depth == 0) topPasses++ else nestedLeft--
            view.target.bindWrite(true)
            applyScissor(view.scissor)
            composite(wallDepthPoly(face.polygon, view, job), null, view.projection, mask = PortalMaskProjection.of(view, job))
            return true
        }

        if (irisMode) return facePass(ctx, view, job, vPos, vView, oblique, base, face.polygon, bounds, null, realLevel)
        val twistBounds = geometryTwist(job)?.bounds()
        val recursive = if (view.depth > 0 && view.foreign == 0 && job.world == null && !job.mirror) {
            val w = view.target.width
            val h = view.target.height
            PortalTerrain.RecursivePass(
                job.planeB, withFarScaled(base), bounds[0] * 2f / w - 1f, bounds[2] * 2f / w - 1f,
                bounds[1] * 2f / h - 1f, bounds[3] * 2f / h - 1f,
            )
        } else null
        val key = passKey(view, job)
        ctx.terrain.setPass(key, vView, recursive)
        try {
            val warmFrustum = if (recursive != null) {
                cropFrustum(vView, recursive.projection, recursive.minX, recursive.maxX, recursive.minY, recursive.maxY, vPos)
            } else Frustum(vView, base).also { it.prepare(vPos.x, vPos.y, vPos.z) }
            ctx.mc.profiler.push("terrain_prepare")
            PortalTerrain.reach = PortalTerrain.reachOf(view.depth + 1, toExit(job, vPos))
            val prepared =
                ctx.terrain.prepare(ctx.lr, ctx.level, vPos, warmFrustum, twistBounds)
            ctx.mc.profiler.pop()

            return facePass(ctx, view, job, vPos, vView, oblique, base, face.polygon, bounds, prepared, realLevel)
        } finally {
            ctx.terrain.setPass(null, null)
        }
    }

    internal fun logNotRepeated(job: Job, view: View, other: PortalControllerBlockEntity) {
        if (jobCollector.logSkipsThisFrame) LOGGER.info(
            "[portal] job to {} at depth {} gets views of its own: portal {} can be seen in it",
            job.b.blockPos, view.depth, other.blockPos
        )
    }

    internal fun passKey(view: View, job: Job): Long =
        ((portalKey(view.exit) * 31 + portalKey(job.a)) * 31 + portalKey(job.b)) * 31 + view.depth

    private fun facePass(
        ctx: Ctx, view: View, job: Job, vPos: Vec3, vView: Matrix4f, oblique: Matrix4f, base: Matrix4f,
        poly: List<Vector3f>, bounds: IntArray, prepared: Any?, realLevel: Boolean,
    ): Boolean {
        val logSkip = jobCollector.logSkipsThisFrame
        val main = view.target
        val w = main.width
        val h = main.height
        val sx = bounds[0]
        val sy = bounds[1]
        val ex = bounds[2]
        val ey = bounds[3]

        val parentProjectionWidth = w * view.scale
        val childMinX = if (job.mirror) parentProjectionWidth - ex else sx.toFloat()
        val childMaxX = if (job.mirror) parentProjectionWidth - sx else ex.toFloat()
        val childStart = floor(childMinX).toInt().coerceIn(0, w - 1)
        val childEnd = ceil(childMaxX).toInt().coerceIn(childStart + 1, w)
        val rect = intArrayOf(childStart, sy, childEnd - childStart, ey - sy)

        val childScale = 1f
        val ratio = childScale / view.scale

        passes++
        if (view.depth == 0) {
            topPasses++
        } else if (!realLevel) {
            if (nestedLeft <= 0 && job.priority) priorityLeft-- else nestedLeft--
        }
        val childTarget = targetFor(view.depth + 1, main, 1f)
        val unrotated = view.unrotated && job.transform.isTranslation

        val renderBase = if (irisMode) IrisPortalFrames.closeExitProjection(base, job.planeB, vPos) else base
        val twistBounds = geometryTwist(job)?.bounds()
        val faceFrustum = if (twistBounds != null && ctx.terrain !== VanillaTerrain) {
            Frustum(vView, twistCullProjection(renderBase)).also { it.prepare(vPos.x, vPos.y, vPos.z) }
        } else {
            cropFrustum(
                vView,
                if (irisMode) renderBase else ctx.baseProjection,
                childMinX / parentProjectionWidth * 2f - 1f,
                childMaxX / parentProjectionWidth * 2f - 1f,
                sy.toFloat() / (h * view.scale) * 2f - 1f,
                ey.toFloat() / (h * view.scale) * 2f - 1f,
                vPos
            )
        }

        val childProjection = if (irisMode) mapToCorner(renderBase, childScale) else base
        val childRect = if (irisMode) scaleRect(rect, ratio, childTarget.width, childTarget.height) else rect
        val childForeign = if (view.foreign > 0 || isForeign(ctx)) view.foreign + 1 else 0
        val nestAllowed = childForeign == 0 ||
            childForeign < (if (irisMode) min(crossDimDepth, crossDimDepthIris) else crossDimDepth)
        val chainOn = job.priority && priorityLeft > 0
        val deepView = PortalTracer.active() && (view.deepView || job.a?.deepView == true)
        val nests = nestAllowed && view.depth + 1 < maxDepth &&
            (nestedLeft > 0 || deepView || chainOn || (copyRecursion && (view.depth == 0 || realLevel)))
        val childView = if (nests) View(
            vPos, vView, if (irisMode) childProjection else oblique, childTarget, view.depth + 1, childRect,
            faceFrustum, job.b, unrotated, job.planeB, job, scale = childScale, foreign = childForeign
        ) else null
        // Iris: the child's jobs and which of them render are decided before its frame is drawn, so the frame
        // draws placeholders for exactly those portals (none if there is no child view).
        var childJobs: List<Job>? = null
        var childRendered: Set<Job>? = null
        if (childView != null) {
            childView.occlusionPath = PortalOcclusionQueries.Path(view.occlusionPath, job.a, job.b)
            childView.deepView = deepView
            childView.occlusionIris = irisMode
            childView.occlusionEnabled = view.occlusionEnabled && twistBounds == null &&
                job.a?.dynamicGeometry != true && !job.b.dynamicGeometry
            childJobs = jobCollector.collectJobs(ctx.level, childView)
            childView.jobs = childJobs
            if (irisMode && IrisCompat.portalPlaceholders) childRendered = irisRenderedJobs(ctx, childView, childJobs)
        }
        if (immPtlStencil && view.depth == 0) GL11.glDisable(GL11.GL_STENCIL_TEST)

        val previousOcclusion = pendingOcclusionView
        pendingOcclusionView = childView
        try {
            if (irisMode) {
                lastTerrainFog = null
                val savedCull = irisCullProjection
                val savedPlanes = irisPlaceholderPlanes
                irisPlaceholderPlanes = childJobs?.filter { it.a?.apertureMask == null && childRendered?.contains(it) == true }?.map { it.planeA }
                    ?: emptyList()
                irisCullProjection = if (twistBounds != null) twistCullProjection(renderBase) else if (!IrisCompat.cullToPortalRect) null else cropProjection(
                    renderBase,
                    childMinX / parentProjectionWidth * 2f - 1f,
                    childMaxX / parentProjectionWidth * 2f - 1f,
                    sy.toFloat() / (h * view.scale) * 2f - 1f,
                    ey.toFloat() / (h * view.scale) * 2f - 1f,
                )
                try {
                    drawDestination(
                        ctx.withBaseProjection(childProjection), childTarget, rect, unrotated, vPos, vView, oblique,
                        job, faceFrustum, view.depth + 1
                    )
                } finally {
                    irisCullProjection = savedCull
                    irisPlaceholderPlanes = savedPlanes
                }
            } else try {
                ctx.mc.profiler.push("terrain_lists")
                // The views inside of this one have changed it.
                PortalTerrain.reach = PortalTerrain.reachOf(view.depth + 1, toExit(job, vPos))
                val ready = ctx.terrain.beginFace(ctx.lr, ctx.level, vPos, faceFrustum, prepared, job.planeB, twistBounds)
                ctx.mc.profiler.pop()
                if (!ready) {
                    if (logSkip) LOGGER.info("[portal] job to {} at depth {} skipped: terrain beginFace", job.b.blockPos, view.depth)
                    return false
                }
                SablePortalCulling.cullFor(ctx.level, vPos, faceFrustum)
                lastTerrainFog = null
                drawDestination(
                    ctx.withBaseProjection(base), childTarget, rect, unrotated, vPos, vView, oblique, job, faceFrustum,
                    view.depth + 1
                )
            } finally {
                ctx.terrain.endFace(ctx.lr)
                SablePortalCulling.restoreMain()
            }
        } finally {
            pendingOcclusionView = previousOcclusion
        }
        val childFog = lastTerrainFog

        if (childView != null) {
            childView.fog = childFog
            renderView(ctx, childView, childJobs, childRendered)
            childTarget.bindWrite(true)
        } else if (view.depth + 1 >= maxDepth) {

            closeFinalOpening(ctx, job, vPos, vView, if (irisMode) childProjection else oblique, childTarget, childRect, faceFrustum)
        }

        if (job.a?.noFog == true && !job.mirror) {
            PortalEndImage.remember(job.a, view.depth, childTarget, childRect, frame) {
                PortalEndImage.quad(job.a.portalPlane.corners, view.pos, view.view, view.projection)
            }
            childTarget.bindWrite(true)
        }

        ctx.mc.profiler.push("composite")
        applyScissor(childRect)
        forceAlpha(oblique)

        val uvScale = if (irisMode) 0.5f * ratio else 0.5f
        val uvOffset = if (irisMode) 0.5f * ratio else 0.5f

        view.target.bindWrite(true)
        applyScissor(view.scissor)
        if (immPtlStencil && view.depth == 0) GL11.glEnable(GL11.GL_STENCIL_TEST)
        val tex = if (debugNestedMagenta && view.depth > 0) null else childTarget.colorTextureId
        val fog = if (job.world != null && job.a?.isInfinite == true) {
            infiniteSurfaceFog(ctx, view, job, vPos, vView, childFog)
        } else fogOf(view)
        PortalGpuProfiler.measure(PortalGpuProfiler.Stage.COMPOSITE) {
            val uvOffsetX = if (job.mirror && irisMode) childScale - uvOffset else uvOffset
            composite(wallDepthPoly(poly, view, job), tex, view.projection, uvScale, uvOffset, fog,
                flipX = job.mirror, uvOffsetX = uvOffsetX, mask = PortalMaskProjection.of(view, job))
        }
        ctx.mc.profiler.pop()
        return true
    }

    @JvmField
    var repeatedTerrainRecursion = true

    @JvmField
    var repeatedTranslucent = true

    @JvmField
    var repeatedClipCaps = true

    @JvmField
    var repeatedObjectLayers = 6

    @JvmField
    var repeatedParticleLayers = 6

    @JvmField
    var repeatedFogTail = true

    @JvmField
    var recursionFog = true

    @JvmField
    var endImageDepth = 0.5f

    @JvmField
    var detailPixels = 48f

    internal const val NO_FOG = 1e6f

    @JvmField
    var recursionFogStart = maxDepth - 4f

    @JvmField
    var recursionFogEnd = maxDepth.toFloat()

    internal val fogEnd: Float get() = min(recursionFogEnd, maxDepth.toFloat())
    internal val fogStart: Float get() = fogEnd - max(recursionFogEnd - recursionFogStart, 0.5f)

    internal var frameFog: Fog? = null
    internal var frameEye: Vec3 = Vec3.ZERO

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun invSmooth(y: Float): Double = 0.5 - sin(asin(1.0 - 2.0 * y.coerceIn(0f, 1f)) / 3.0)

    internal fun tunnelFog(
        depth: Int, near: Double, hop: Double, vStart: Float, vEnd: Float, loaded: Float,
        s: Float = fogStart, e: Float = fogEnd,
    ): FloatArray? {
        if (!recursionFog || hop < 0.05 || e <= s) return null
        val a0 = smooth(s, e, depth - 1f)
        val a1 = smooth(s, e, depth.toFloat())

        if (a0 >= 0.999f) return floatArrayOf(-2f, -1f)
        if (a1 <= 0f) {
            val shift = ((depth - 1) * hop).toFloat()
            val end = min(vEnd + shift, loaded)
            return floatArrayOf(min(vStart + shift, end - 1f), end)
        }

        val x0 = invSmooth(a0)
        val slope = (invSmooth(a1) - x0) / hop
        val rampStart = (near - x0 / slope).toFloat()
        val rampEnd = (rampStart + 1.0 / slope).toFloat()
        val end = min(rampEnd, loaded)
        return floatArrayOf(min(rampStart, end - 1f), end)
    }

    internal fun tunnelFogFor(job: Job, eye: Vec3, depth: Int, vStart: Float, vEnd: Float, renderDistance: Float,
                              s: Float = fogStart, e: Float = fogEnd): FloatArray? {
        if (!recursionFog) return null
        val dB = job.planeB.signedDistance(eye)
        val dA = job.planeA.signedDistance(eye)
        val near: Double
        val far: Double
        if (dA * dB > 0.0 && abs(dA) > abs(dB)) {
            near = abs(dB); far = abs(dA)
        } else {
            near = eye.distanceTo(job.planeB.center); far = eye.distanceTo(job.planeA.center)
        }
        if (far - near < 0.05) return null

        val b = job.planeB.box
        val fromPlayer = Vec3(
            frameEye.x.coerceIn(b.minX, b.maxX), frameEye.y.coerceIn(b.minY, b.maxY), frameEye.z.coerceIn(b.minZ, b.maxZ)
        ).distanceTo(frameEye)

        val loaded = (near + max(16.0, renderDistance - fromPlayer)).toFloat()
        return tunnelFog(depth, near, far - near, vStart, vEnd, loaded, s, e)
    }

    internal fun fillWithImage(
        portal: PortalControllerBlockEntity?, depth: Int, poly: List<Vector3f>, target: RenderTarget,
        eye: Vec3, view: Matrix4f, projection: Matrix4f,
    ): Boolean {
        if (portal == null || !portal.noFog || portal.isInfinite) return false
        val to = PortalEndImage.quad(portal.portalPlane.corners, eye, view, projection)
        val mask = PortalMaskProjection.of(portal, eye, view, projection)
        return withImageState { PortalEndImage.fill(portal, depth, poly, to, target, frame, mask) }
    }

    internal inline fun withImageState(draw: () -> Boolean): Boolean {
        RenderSystem.enableDepthTest()
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
        RenderSystem.depthMask(true)
        RenderSystem.colorMask(true, true, true, false)
        RenderSystem.disableBlend()
        RenderSystem.disableCull()
        GL11.glEnable(GL32.GL_DEPTH_CLAMP)
        try {
            return draw()
        } finally {
            GL11.glDisable(GL32.GL_DEPTH_CLAMP)
            RenderSystem.colorMask(true, true, true, true)
            RenderSystem.enableCull()
        }
    }

    private fun closeFinalOpening(
        ctx: Ctx, job: Job, vPos: Vec3, vView: Matrix4f, projection: Matrix4f, target: TextureTarget,
        rect: IntArray, frustum: Frustum,
    ) {
        if (!recursionFog || (irisMode && job.a?.noFog != true) || job.world != null || job.mirror ||
            (geometryTwist(job) != null && job.a?.noFog != true)) return
        val color = (lastTerrainFog ?: frameFog)?.color ?: if (irisMode) Fog.capture().color else return
        val pv = Matrix4f(projection).mul(vView)

        for (p in pairs(ctx.level)) {
            if (!samePortal(p.b, job.b) || samePortal(p.a, job.b) || p.mirror) continue
            if (!p.accepts(vPos) || !frustum.isVisible(p.cullBox)) continue
            val poly = projectQuad(openCorners(p.a, p.planeA, vPos), vPos, vView, projection, nearPlaneClip = true) ?: continue
            val level = p.a.level as? ClientLevel ?: continue
            val filled = wallDepthPoly(poly, wallDepthCorrection(p.planeA, vPos, pv, target.width, target.height,
                hasWallBacking(level, p.planeA, vPos)))
            target.bindWrite(true)
            applyScissor(rect)
            if (p.a.noFog && samePortal(p.a, job.a)) {
                val last = View(vPos, vView, projection, target, maxDepth, rect, frustum, job.b, false, job.planeB, job)
                last.fog = lastTerrainFog
                if (closeWithRoom(ctx, last, job, filled)) continue
            }
            if (fillWithImage(p.a, maxDepth, filled, target, vPos, vView, projection) || irisMode) continue
            withIdentityModelView {

                setProjection(Matrix4f())
                RenderSystem.enableDepthTest()
                RenderSystem.depthFunc(GL11.GL_LEQUAL)
                RenderSystem.depthMask(true)
                RenderSystem.colorMask(true, true, true, false)
                RenderSystem.disableBlend()
                RenderSystem.disableCull()

                GL11.glEnable(GL32.GL_DEPTH_CLAMP)

                RenderSystem.setShader { GameRenderer.getPositionShader() }
                RenderSystem.setShaderColor(color[0], color[1], color[2], 1f)

                val mask = PortalMaskProjection.of(p.a, vPos, vView, projection)
                if (mask != null) {
                    PortalSurfaceProgram.solid(filled, mask, color)
                } else {
                    val buf = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_FAN, DefaultVertexFormat.POSITION)
                    for (v in filled) buf.addVertex(v.x, v.y, v.z - PORTAL_NDC_DEPTH_BIAS)
                    BufferUploader.drawWithShader(buf.buildOrThrow())
                }
                GL11.glDisable(GL32.GL_DEPTH_CLAMP)

                RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
                RenderSystem.colorMask(true, true, true, true)
                RenderSystem.enableCull()
            }
            setProjection(projection)
        }
    }

    @JvmField var debugRepeatHoles = false

    private fun bilerp(c: List<Vec3>, s: Double, t: Double): Vec3 {
        val a = c[0].lerp(c[1], s)
        val b = c[3].lerp(c[2], s)
        return a.lerp(b, t)
    }

    @JvmStatic
    fun flushDeferredComposites() {
        if (!ImmPtlCompat.isRenderingPortal() && !ClientDimensions.isSwapped) {
            val world = Minecraft.getInstance().level
            if (world == null) {
                PortalMaskTextures.clear()
                PortalStencilTarget.releaseRepeatTarget()
                PortalEndImage.clear()
                PortalStencilTarget.repeatTargetUnsupported = false
                PortalGpuProfiler.clear()
                PortalOcclusionQueries.clear()
                RepeatVisibility.clear()
                IrisPlaceholderDepth.clear()
            }
        }
        pendingIris?.let { (val lr, val deltaTracker, val camera, val gameRenderer, val view, val projection, val jobs, val placeholderJobs) ->
            pendingIris = null
            if (!active && IrisCompat.shaderPackActive()) {
                renderPass(
                    lr,
                    deltaTracker,
                    camera,
                    gameRenderer,
                    view,
                    projection, nested = false, iris = true, irisJobs = jobs,
                    placeholderJobs = placeholderJobs,
                )
            }
        }
        if (ImmPtlCompat.isRenderingPortal()) return

    }

    private fun drawDestination(
        ctx: Ctx,
        target: TextureTarget,
        rect: IntArray,
        unrotated: Boolean,
        vPos: Vec3,
        vView: Matrix4f,
        oblique: Matrix4f,
        job: Job,
        faceFrustum: Frustum,
        depth: Int,
        terrainFogOffset: Float = 0f,
    ) {
        val savedViewerRotation = Matrix3f(viewerRotation)
        viewerRotation.set(mainViewInverse).mul(Matrix3f().set(vView))

        ctx.mc.profiler.push("destination_d$depth")
        try {
            val realGpu = PortalGpuProfiler.begin(PortalGpuProfiler.Stage.REAL_VIEW)
            try {
                withCameraAt(ctx.camera, vPos, vView) {
                    drawDestinationBody(ctx, target, rect, unrotated, vPos, vView, oblique, job, faceFrustum, depth,
                        terrainFogOffset)
                }
            } finally { PortalGpuProfiler.end(realGpu) }
        } finally {
            viewerRotation.set(savedViewerRotation)
            ctx.mc.profiler.pop()
        }
    }

    private fun drawDestinationBody(
        ctx: Ctx,
        target: TextureTarget,
        rect: IntArray,
        unrotated: Boolean,
        vPos: Vec3,
        vView: Matrix4f,
        oblique: Matrix4f,
        job: Job,
        faceFrustum: Frustum,
        depth: Int,
        terrainFogOffset: Float = 0f,
    ) {
        if (irisMode) {
            irisDestinationBody(ctx, target, vPos, vView, job, depth, portalRect = rect)
            SablePortalCulling.restoreMain()
            return
        }

        val drawn = IrisCompat.withLevelPipeline(ctx.lr) {
            vanillaDestinationBody(ctx, target, rect, unrotated, vPos, vView, oblique, job, faceFrustum, depth,
                terrainFogOffset)
        }
        if (!drawn) {
            applyScissor(rect)
            target.setClearColor(0f, 0f, 0f, 1f)
            target.clear(Minecraft.ON_OSX)
            target.bindWrite(true)
        }
    }

    internal fun toExit(job: Job, eye: Vec3): Float = job.planeB.closestOnPlane(eye).distanceTo(eye).toFloat()

    internal fun limitFog(fog: FloatArray, limit: Float): FloatArray {
        if (fog[1] <= limit) return fog
        return fog.copyOf().also {
            it[0] = min(fog[0], limit - Mth.clamp(limit / 10f, 4f, 64f))
            it[1] = limit
        }
    }

    internal fun geometryTwist(job: Job): PortalGeometryInterpolation.Twist? {
        if (job.mirror) return null
        val entry = job.a ?: return null
        return PortalGeometryInterpolation.pairField(entry, job.b, job.transform)
    }

    private fun vanillaDestinationBody(
        ctx: Ctx,
        target: TextureTarget,
        rect: IntArray,
        unrotated: Boolean,
        vPos: Vec3,
        vView: Matrix4f,
        oblique: Matrix4f,
        job: Job,
        faceFrustum: Frustum,
        depth: Int,
        terrainFogOffset: Float = 0f,
    ) {

        val mc = ctx.mc
        val camera = ctx.camera
        val partial = ctx.partial
        val renderDistance = ctx.gameRenderer.renderDistance

        if (!job.mirror && ctx.world == null) ImmPtlViews.prepareTarget(ctx.level, target, depth)

        val fogPos = fogSamplePos(ctx.level, job, vPos)
        val fluid = withCameraAt(camera, fogPos, vView) {
            setupFogColor(ctx)
            camera.fluidInCamera
        }
        val otherFluid = camera.fluidInCamera != fluid
        fun withExitFluid(draw: () -> Unit) = if (otherFluid) withCameraAt(camera, fogPos, vView, draw) else draw()

        val fog = RenderSystem.getShaderFogColor()
        target.setClearColor(fog[0], fog[1], fog[2], 1f)

        applyScissor(rect)
        target.clear(Minecraft.ON_OSX)

        val copiedSky = unrotated && ctx.world == null && !insideImmPtl && skyFrame == frame &&
            frameFog?.let { sameColor(it.color, fog) } == true
        if (copiedSky) copySkyInto(target)
        target.bindWrite(true)

        val modelView = RenderSystem.getModelViewStack()
        modelView.identity()
        modelView.mul(vView)
        RenderSystem.applyModelViewMatrix()

        RenderSystem.colorMask(true, true, true, true)
        RenderSystem.depthMask(true)
        RenderSystem.enableDepthTest()
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
        setProjection(ctx.baseProjection)

        val cam = camera.position
        val pose = PoseStack()
        val foggy =
            ctx.level
                .effects()
                .isFoggyAt(Mth.floor(cam.x), Mth.floor(cam.z)) || mc.gui.bossOverlay.shouldCreateWorldFog()

        if (!copiedSky) {
            withIdentityModelView {
                RenderSystem.setShader { GameRenderer.getPositionShader() }
                withExitFluid {
                    ctx.lr.renderSky(vView, ctx.baseProjection, partial, camera, foggy) {
                        FogRenderer.setupFog(camera, FogRenderer.FogMode.FOG_SKY, renderDistance, foggy, partial)
                    }
                }
            }

            RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
            RenderSystem.depthMask(true)
        }

        val limit = PortalTerrain.limit(renderDistance, toExit(job, vPos))
        val terrainDistance = max(min(renderDistance, limit), 32f)
        withExitFluid { FogRenderer.setupFog(camera, FogRenderer.FogMode.FOG_TERRAIN, terrainDistance, foggy, partial) }
        if (terrainFogOffset > 0f && !foggy && fluid == FogType.NONE &&
            RenderSystem.getShaderFogEnd() >= terrainDistance * 0.9f
        ) {
            RenderSystem.setShaderFogStart(RenderSystem.getShaderFogStart() + terrainFogOffset)
            RenderSystem.setShaderFogEnd(RenderSystem.getShaderFogEnd() + terrainFogOffset)
        }
        var recursive = false

        val ref = frameFog

        if (ref != null && !insideImmPtl && ctx.world == null && !foggy && fluid == FogType.NONE &&
            RenderSystem.getShaderFogEnd() >= terrainDistance * 0.9f
        ) {
            val range = if (depth > 1 && job.a?.noFog == true) floatArrayOf(NO_FOG, NO_FOG * 2f)
            else tunnelFogFor(job, vPos, depth, ref.start, ref.end, max(renderDistance, 32f))?.let { limitFog(it, limit) }
            range?.let { [start, end] ->
                RenderSystem.setShaderFogStart(start)
                RenderSystem.setShaderFogEnd(end)
                recursive = true
            }
        }

        lastTerrainFog = Fog.capture().let { if (recursive) Fog(it.start, it.end, it.shape, it.color, true) else it }

        val profiler = mc.profiler
        profiler.push("terrain")
        setProjection(oblique)
        val twist = geometryTwist(job)
        if (twist != null) PortalGeometryInterpolation.begin(twist, vPos, ctx.level)
        try {
            DhPortalLods.around(mc, target, rect, ctx.baseProjection, vView, depth) {
                ctx.acc.`bp$RenderSectionLayer`(RenderType.solid(), vPos.x, vPos.y, vPos.z, vView, oblique)
            }
            ctx.acc.`bp$RenderSectionLayer`(RenderType.cutoutMipped(), vPos.x, vPos.y, vPos.z, vView, oblique)
            ctx.acc.`bp$RenderSectionLayer`(RenderType.cutout(), vPos.x, vPos.y, vPos.z, vView, oblique)

            for (layer in BlockRenderLayers.layers.values) {
                ctx.acc.`bp$RenderSectionLayer`(layer, vPos.x, vPos.y, vPos.z, vView, oblique)
            }
        } finally {
            if (twist != null) PortalGeometryInterpolation.end(warnIfUnused = true)
            profiler.pop()
        }

        SablePortalCulling.renderAfterSections(ctx.level, vPos, vView, oblique, ctx.partial)

        if (!job.mirror && capsEnabled(job.a, job.b)) {
            profiler.push("clip_caps")
            try {
                drawClipCaps(job, vPos, vView, oblique, ctx.acc.`bp$getRenderBuffers`().bufferSource())
            } finally {
                profiler.pop()
            }
        }

        pendingOcclusionView?.let { PortalOcclusionQueries.submit(it, target) }

        val objectRegion = if (depth <= objectsMaxDepth) null else tunnelRegion(job)
        val objectsHere = debugStage >= 4 &&
            (depth <= objectsMaxDepth || (deepTunnelObjects && objectRegion != null))
        if (debugBlockEntities && !objectsHere) {
            LOGGER.info(
                "[portal-be] depth={} SKIPPED objects: objectsMaxDepth={} tunnelRegion={}",
                depth, objectsMaxDepth, tunnelRegion(job)
            )
        }
        if (objectsHere) {
            profiler.push("objects")
            rebind(target, rect)
            applyViewState(vView, oblique)
            renderObjects(
                ctx, vPos, job.transform, faceFrustum,
                job.planeA.takeUnless { job.mirror || job.world != null }, objectRegion,
                hideSelf = job.a?.noSelfRender == true,
                depth = depth, exit = job.planeB,
                view = vView,
                showNearSelf = job.mirror || vView.determinant3x3() < 0f,
            )
            profiler.pop()
        }

        if (debugStage >= 4 && depth <= FlywheelPortals.maxDepth && ctx.world == null) {
            profiler.push("flywheel")
            FlywheelPortals.render(
                ctx.lr, ctx.level, ctx.acc.`bp$getRenderBuffers`(), camera, vView, oblique, partial, target, rect
            )
            applyViewState(vView, oblique)
            profiler.pop()
        }

        val rbs = ctx.acc.`bp$getRenderBuffers`()
        val bufs = rbs.bufferSource()

        bufs.endBatch(RenderType.entitySolid(InventoryMenu.BLOCK_ATLAS))
        bufs.endBatch(RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS))
        bufs.endBatch(RenderType.entityCutoutNoCull(InventoryMenu.BLOCK_ATLAS))
        bufs.endBatch(RenderType.entitySmoothCutout(InventoryMenu.BLOCK_ATLAS))

        bufs.endBatch(RenderType.solid())
        bufs.endBatch(RenderType.endPortal())
        bufs.endBatch(RenderType.endGateway())
        bufs.endBatch(Sheets.solidBlockSheet())
        bufs.endBatch(Sheets.cutoutBlockSheet())
        bufs.endBatch(Sheets.bedSheet())
        bufs.endBatch(Sheets.shulkerBoxSheet())
        bufs.endBatch(Sheets.signSheet())
        bufs.endBatch(Sheets.hangingSignSheet())
        bufs.endBatch(Sheets.chestSheet())
        rbs.outlineBufferSource().endOutlineBatch()

        bufs.endLastBatch()
        bufs.endBatch(Sheets.translucentCullBlockSheet())
        bufs.endBatch(Sheets.bannerSheet())
        bufs.endBatch(Sheets.shieldSheet())
        bufs.endBatch(RenderType.armorEntityGlint())
        bufs.endBatch(RenderType.glint())
        bufs.endBatch(RenderType.glintTranslucent())
        bufs.endBatch(RenderType.entityGlint())
        bufs.endBatch(RenderType.entityGlintDirect())
        bufs.endBatch(RenderType.waterMask())

        drawCracks(ctx, rbs, vPos, vView, oblique)
        rbs.crumblingBufferSource().endBatch()

        if (!ctx.mc.options.hideGui) {
            PortalPick.target?.let { (val b, val inner) ->
                val hit = inner as? BlockHitResult ?: return@let
                if (depth != 1 || b !== job.b || hit.type == HitResult.Type.MISS) return@let

                val entity = camera.entity ?: return@let
                val pos = hit.blockPos
                val state = ctx.level.getBlockState(pos)

                if (state.isAir || !ctx.level.worldBorder.isWithinBounds(pos)) return@let

                rebind(target, rect)
                applyViewState(vView, oblique)
                drawOutline(
                    bufs.getBuffer(RenderType.lines()),
                    state.getShape(ctx.level, pos, CollisionContext.of(entity)),
                    pos.x - vPos.x, pos.y - vPos.y, pos.z - vPos.z
                )
                bufs.endBatch(RenderType.lines())
            }
        }

        // Glass and water write depth, so portals behind them have to be drawn first.
        if (!job.mirror && ctx.world == null) {
            profiler.push("immersive_portals")
            rebind(target, rect)
            applyViewState(vView, oblique)
            val key = (portalKey(job.a) * 31 + portalKey(job.b)) * 31 + depth
            if (ImmPtlViews.render(ctx.level, camera, vView, job.planeB, key, depth, target, ctx.terrain::interrupted)) {
                ctx.terrain.interrupted()
                rebind(target, rect)
                applyViewState(vView, oblique)
            }
            profiler.pop()
        }

        pendingOcclusionView?.takeIf { it.deepView && it.target === target }?.let { child ->
            child.fog = lastTerrainFog
            for (deeper in child.jobs.orEmpty()) {
                if (!PortalTracer.wants(ctx, child, deeper)) continue
                if (PortalGpuProfiler.measure(PortalGpuProfiler.Stage.TRACED) { PortalTracer.draw(ctx, child, deeper) }) {
                    child.traced += deeper
                }
            }
            if (child.traced.isNotEmpty()) {
                rebind(target, rect)
                applyViewState(vView, oblique)
            }
        }

        val lightTexture = mc.gameRenderer.lightTexture()
        val partialTicks = ctx.deltaTracker.gameTimeDeltaTicks
        val frustum = Frustum(vView, oblique).also { it.prepare(vPos.x, vPos.y, vPos.z) }

        withCameraAt(camera, vPos, vView) {
            profiler.push("translucent")

            if (twist != null) PortalGeometryInterpolation.begin(twist, vPos, ctx.level)
            try {
                ctx.terrain.drawTranslucent(vPos) {
                    ctx.acc.`bp$RenderSectionLayer`(RenderType.translucent(), vPos.x, vPos.y, vPos.z, vView, oblique)
                }
            } finally {
                if (twist != null) PortalGeometryInterpolation.end()
            }

            bufs.endBatch(RenderType.lines())
            bufs.endBatch()

            if (twist != null) PortalGeometryInterpolation.begin(twist, vPos, ctx.level)
            try {
                ctx.acc.`bp$RenderSectionLayer`(RenderType.tripwire(), vPos.x, vPos.y, vPos.z, vView, oblique)
            } finally {
                if (twist != null) PortalGeometryInterpolation.end()
            }
            profiler.pop()

            profiler.push("particles")
            rebind(target, rect)
            applyViewState(vView, oblique)
            SelfParticles.hiding = job.a?.noSelfRender == true && camera.entity.level() === ctx.level
            try {
                PlatformRendering.renderParticles(mc.particleEngine, lightTexture, camera, partialTicks, frustum) { true }
            } finally {
                SelfParticles.hiding = false
            }
            profiler.pop()

            if (ctx.world == null) {
                profiler.push("staff")
                rebind(target, rect)
                applyViewState(vView, oblique)
                StaffPortalRender.render(partial)
                profiler.pop()
            }

            if (portalClouds && depth == 1 && mc.options.cloudsType != CloudStatus.OFF) {
                profiler.push("clouds")
                rebind(target, rect)
                val cloudKey = job.b.blockPos.asLong() xor (ctx.world?.dim?.hashCode()?.toLong() ?: 0L)
                PortalClouds.render(ctx.lr, cloudKey, frame) {
                    ctx.lr.renderClouds(pose, vView, oblique, partialTicks, vPos.x, vPos.y, vPos.z)
                }
                profiler.pop()
            }

            profiler.push("weather")
            rebind(target, rect)
            applyViewState(vView, oblique)
            RenderSystem.depthMask(false)
            ctx.acc.`bp$renderSnowAndRain`(lightTexture, partialTicks, vPos.x, vPos.y, vPos.z)
            ctx.acc.`bp$renderWorldBorder`(camera)
            RenderSystem.depthMask(true)
            profiler.pop()

            rebind(target, rect)
            bufs.endLastBatch()
        }
    }

    internal fun irisDestinationBody(
        ctx: Ctx, target: TextureTarget, vPos: Vec3, vView: Matrix4f, job: Job, depth: Int, stencilCopy: Boolean = false,
        portalRect: IntArray? = null,
    ) {
        val modelView = RenderSystem.getModelViewStack()
        modelView.identity()
        RenderSystem.applyModelViewMatrix()

        val key = ((portalKey(job.a) * 31 + portalKey(job.b)) * 31 + depth) * 2
        val eye = ctx.camera.entity.getEyePosition(ctx.partial)
        val spectator = (ctx.camera.entity as? LocalPlayer)?.isSpectator == true
        val noSelf = job.a?.noSelfRender == true
        val hidden = spectator || noSelf
        val reflected = job.mirror || vView.determinant3x3() < 0f
        val showSelf = !hidden && (reflected || eye == null || eye.distanceToSqr(vPos) >= SELF_HIDE_RADIUS * SELF_HIDE_RADIUS)
        SelfParticles.hiding = noSelf && ctx.camera.entity.level() === ctx.level

        val twist = geometryTwist(job)
        if (twist != null) PortalGeometryInterpolation.begin(twist, vPos, ctx.level)

        val limit = PortalTerrain.limit(ctx.gameRenderer.renderDistance, toExit(job, vPos))
            .takeIf { it != PortalTerrain.NO_LIMIT } ?: 0f

        try {
            IrisPortalFrames.renderFrame(
                ctx.lr, ctx.camera, ctx.gameRenderer, ctx.deltaTracker,
                vPos, vView, ctx.baseProjection, job.planeB, depth, key, target, showSelf,
                cullFar = IrisCompat.cullDistanceFor(depth).takeIf { it > 0f } ?: limit,
                drawDistance = limit,
                cullProjection = irisCullProjection,
                capsPlane = job.planeB.takeIf { !job.mirror && capsEnabled(job.a, job.b) },
                capsOwner = job.b,
                hideEntities = false,
                anchorShadows = stencilCopy,
                portalRect = portalRect,
            )
        } finally {
            if (twist != null) PortalGeometryInterpolation.end(warnIfUnused = true)
            SelfParticles.hiding = false
        }
        target.bindWrite(true)
    }

    private fun drawCracks(ctx: Ctx, rbs: RenderBuffers, vPos: Vec3, vView: Matrix4f, oblique: Matrix4f) {
        val progress = (ctx.lr as LevelRendererDestructionAccessor).`bp$getDestructionProgress`()
        if (progress.isEmpty()) return
        applyViewState(vView, oblique)
        val crumbling = rbs.crumblingBufferSource()
        val blockRenderer = ctx.mc.blockRenderer
        val pose = PoseStack()
        for (entry in progress.long2ObjectEntrySet()) {
            val stages = entry.value
            if (stages.isNullOrEmpty()) continue
            val pos = BlockPos.of(entry.longKey)
            val dx = pos.x - vPos.x
            val dy = pos.y - vPos.y
            val dz = pos.z - vPos.z
            if (dx * dx + dy * dy + dz * dz > 1024.0) continue
            val stage = stages.last().progress
            pose.pushPose()
            pose.translate(dx, dy, dz)
            val consumer = SheetedDecalTextureGenerator(
                crumbling.getBuffer(ModelBakery.DESTROY_TYPES[stage]), pose.last(), 1.0f
            )
            blockRenderer.renderBreakingTexture(ctx.level.getBlockState(pos), pos, ctx.level, pose, consumer)
            pose.popPose()
        }
    }

    private fun drawOutline(consumer: VertexConsumer, shape: VoxelShape, x: Double, y: Double, z: Double) {
        shape.forAllEdges { x0, y0, z0, x1, y1, z1 ->
            var nx = (x1 - x0).toFloat()
            var ny = (y1 - y0).toFloat()
            var nz = (z1 - z0).toFloat()
            val len = Mth.sqrt(nx * nx + ny * ny + nz * nz)
            nx /= len; ny /= len; nz /= len
            consumer.addVertex((x0 + x).toFloat(), (y0 + y).toFloat(), (z0 + z).toFloat())
                .setColor(0f, 0f, 0f, 0.4f).setNormal(nx, ny, nz)
            consumer.addVertex((x1 + x).toFloat(), (y1 + y).toFloat(), (z1 + z).toFloat())
                .setColor(0f, 0f, 0f, 0.4f).setNormal(nx, ny, nz)
        }
    }

    internal fun applyViewState(vView: Matrix4f, projection: Matrix4f) {
        val mv = RenderSystem.getModelViewStack()
        mv.identity()
        mv.mul(vView)
        RenderSystem.applyModelViewMatrix()
        setProjection(projection)
        RenderSystem.enableDepthTest()
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
    }

    private fun rebind(target: RenderTarget, rect: IntArray) {
        target.bindWrite(true)
        applyScissor(rect)
    }

    internal fun targetFor(depth: Int, parent: RenderTarget, scale: Float): TextureTarget {
        val w = max(1, (parent.width * scale).roundToInt())
        val h = max(1, (parent.height * scale).roundToInt())
        while (targets.size < depth) targets.add(TextureTarget(w, h, true, Minecraft.ON_OSX).also {
            it.setFilterMode(GL11.GL_LINEAR)
        })
        val t = targets[depth - 1]
        if (t.width != w || t.height != h) t.resize(w, h, Minecraft.ON_OSX)
        return t
    }

    internal fun mapToCorner(projection: Matrix4f, s: Float): Matrix4f {
        if (s >= 1f) return projection
        val m = Matrix4f()
        m.m00(s); m.m11(s)
        m.m30(s - 1f); m.m31(s - 1f)
        return m.mul(projection)
    }

    private fun scaleRect(rect: IntArray, k: Float, maxW: Int, maxH: Int): IntArray {
        if (k == 1f) return rect
        val x0 = max(0, floor(rect[0] * k).toInt())
        val y0 = max(0, floor(rect[1] * k).toInt())
        val x1 = min(maxW, ceil((rect[0] + rect[2]) * k).toInt())
        val y1 = min(maxH, ceil((rect[1] + rect[3]) * k).toInt())
        return intArrayOf(x0, y0, max(1, x1 - x0), max(1, y1 - y0))
    }

    internal fun twistCullProjection(projection: Matrix4f): Matrix4f =
        Matrix4f().scaling(0.25f, 0.25f, 1f).mul(projection)

    internal fun applyScissor(rect: IntArray?) {
        if (rect == null) RenderSystem.disableScissor() else RenderSystem.enableScissor(
            rect[0], rect[1], rect[2], rect[3]
        )
    }

    private fun cropProjection(projection: Matrix4f, minX: Float, maxX: Float, minY: Float, maxY: Float): Matrix4f {
        val x0 = max(-1f, minX - NDC_MARGIN)
        val x1 = min(1f, maxX + NDC_MARGIN)
        val y0 = max(-1f, minY - NDC_MARGIN)
        val y1 = min(1f, maxY + NDC_MARGIN)
        val dx = max(x1 - x0, 1e-4f)
        val dy = max(y1 - y0, 1e-4f)
        val crop = Matrix4f()
        crop.m00(2f / dx)
        crop.m11(2f / dy)
        crop.m30(-(x1 + x0) / dx)
        crop.m31(-(y1 + y0) / dy)
        return crop.mul(projection)
    }

    internal fun cropFrustum(
        view: Matrix4f, projection: Matrix4f, minX: Float, maxX: Float, minY: Float, maxY: Float, vPos: Vec3
    ): Frustum {
        val x0 = max(-1f, minX - NDC_MARGIN)
        val x1 = min(1f, maxX + NDC_MARGIN)
        val y0 = max(-1f, minY - NDC_MARGIN)
        val y1 = min(1f, maxY + NDC_MARGIN)
        val dx = max(x1 - x0, 1e-4f)
        val dy = max(y1 - y0, 1e-4f)

        val crop = Matrix4f()
        crop.m00(2f / dx)
        crop.m11(2f / dy)
        crop.m30(-(x1 + x0) / dx)
        crop.m31(-(y1 + y0) / dy)

        return Frustum(view, Matrix4f(crop).mul(projection)).also { it.prepare(vPos.x, vPos.y, vPos.z) }
    }

    internal fun tunnelRegion(job: Job): AABB? {
        val region = job.planeA.quadBox.minmax(job.planeB.quadBox).inflate(2.0)
        return if (region.xsize * region.ysize * region.zsize > 64.0 * 64.0 * 64.0) null else region
    }

    @JvmField var debugBlockEntities = false

    internal fun renderObjects(
        ctx: Ctx, vPos: Vec3, transform: PortalTransform, frustum: Frustum,
        entry: PortalPlane? = null, onlyIn: AABB? = null, hideSelf: Boolean = false,
        depth: Int = -1, exit: PortalPlane? = null, view: Matrix4f,
        showNearSelf: Boolean = false,
    ) {
        val exitBox = exit?.quadBox
        val limit = exit?.let {
            PortalTerrain.limit(ctx.gameRenderer.renderDistance, it.closestOnPlane(vPos).distanceTo(vPos).toFloat())
        }?.toDouble() ?: Double.MAX_VALUE
        val mc = ctx.mc
        val level = ctx.level
        val camera = ctx.camera
        val deltaTracker = ctx.deltaTracker

        if (level.effects().constantAmbientLight()) Lighting.setupNetherLevel() else Lighting.setupLevel()

        val poseStack = PoseStack()
        val buffers = mc.renderBuffers().bufferSource()
        val entityDispatcher = mc.entityRenderDispatcher

        val profiler = mc.profiler
        profiler.push("entities")
        drawPortalEntityBatches { entityBuffers ->
            for (entity in level.entitiesForRendering()) {
                val isSelf = entity === camera.entity
                if (isSelf && hideSelf) continue
                val firstPersonSelf = isSelf && !camera.isDetached && !showNearSelf

                val pt = deltaTracker.getGameTimeDeltaPartialTick(!level.tickRateManager().isEntityFrozen(entity))
                val current = entity.position()
                val interpolated = if (entity.tickCount == 0) current else Vec3(
                    Mth.lerp(pt.toDouble(), entity.xOld, entity.x),
                    Mth.lerp(pt.toDouble(), entity.yOld, entity.y),
                    Mth.lerp(pt.toDouble(), entity.zOld, entity.z),
                )
                val at = interpolated.add(PortalEntityCrossing.arrivalOffset(entity, pt))
                val renderShift = at.subtract(current)
                val renderBox = entity.boundingBox.move(renderShift)
                if (onlyIn != null && !onlyIn.intersects(renderBox)) continue
                val straddling = entry != null && PortalEntityCrossing.straddles(renderBox, entry)
                if (!straddling && at.distanceTo(vPos) > limit) continue
                val cullFrom = cullPoint(at, vPos, exitBox)
                if (!entityDispatcher.shouldRender(entity, frustum, cullFrom.x, cullFrom.y, cullFrom.z) &&
                    !(straddling && frustum.isVisible(PortalEntityCrossing.mapBox(
                        entity.boundingBoxForCulling.move(renderShift), transform
                    )))
                ) continue

                val bp = BlockPos.containing(at)
                if (!straddling && !(level.isOutsideBuildHeight(bp.y) || ctx.terrain.isSectionReady(ctx.lr, bp))) continue

                if (entity.tickCount == 0) {
                    entity.xOld = entity.x
                    entity.yOld = entity.y
                    entity.zOld = entity.z
                }

                if (firstPersonSelf && entity
                        .getEyePosition(pt)
                        .distanceToSqr(vPos) < SELF_HIDE_RADIUS * SELF_HIDE_RADIUS
                ) continue

                val yaw = Mth.rotLerp(pt, entity.yRotO, entity.yRot)

                entityDispatcher.render(
                    entity, at.x - vPos.x, at.y - vPos.y, at.z - vPos.z, yaw, pt, poseStack, entityBuffers,
                    entityDispatcher.getPackedLightCoords(entity, pt)
                )

                if (straddling) {
                    val mappedAt = transform.point(at)
                    val eye = transform.point(entity.getEyePosition(pt))
                    if (firstPersonSelf && eye.distanceToSqr(vPos) < SELF_HIDE_RADIUS * SELF_HIDE_RADIUS) continue
                    poseStack.pushPose()
                    poseStack.translate(mappedAt.x - vPos.x, mappedAt.y - vPos.y, mappedAt.z - vPos.z)
                    if (!transform.isTranslation) poseStack.mulPose(transform.rotationQuaternion())
                    entityDispatcher.render(
                        entity, 0.0, 0.0, 0.0, yaw, pt, poseStack, entityBuffers,
                        entityDispatcher.getPackedLightCoords(entity, pt)
                    )
                    poseStack.popPose()
                }
            }
        }

        profiler.popPush("block_entities")
        val vc = virtualCamera ?: Camera().also { virtualCamera = it }
        CameraPose.fromView(vc, vPos, view)

        val beDispatcher = mc.blockEntityRenderDispatcher
        @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
        beDispatcher.prepare(level, vc, mc.hitResult)

        val anchor = exitBox?.center ?: vPos

        val r = ceil(BLOCK_ENTITY_RADIUS / 16.0).toInt()
        val cx = SectionPos.posToSectionCoord(anchor.x)
        val cz = SectionPos.posToSectionCoord(anchor.z)

        val minY = level.minBuildHeight.toDouble()
        val maxY = level.maxBuildHeight.toDouble()
        val radiusSq = BLOCK_ENTITY_RADIUS * BLOCK_ENTITY_RADIUS

        val x0c = if (onlyIn != null) max(cx - r, SectionPos.posToSectionCoord(onlyIn.minX)) else cx - r
        val x1c = if (onlyIn != null) min(cx + r, SectionPos.posToSectionCoord(onlyIn.maxX)) else cx + r
        val z0c = if (onlyIn != null) max(cz - r, SectionPos.posToSectionCoord(onlyIn.minZ)) else cz - r
        val z1c = if (onlyIn != null) min(cz + r, SectionPos.posToSectionCoord(onlyIn.maxZ)) else cz + r

        var chunksOutFrustum = 0; var chunksMissing = 0
        var seen = 0; var outRegion = 0; var outRadius = 0; var outFrustum = 0; var drawn = 0
        var nearestRejected = Double.MAX_VALUE

        for (chunkX in x0c..x1c) {
            for (chunkZ in z0c..z1c) {
                val x0 = chunkX * 16.0
                val z0 = chunkZ * 16.0
                if (!frustum.isVisible(AABB(x0, minY, z0, x0 + 16.0, maxY, z0 + 16.0))) { chunksOutFrustum++; continue }
                val chunk = level.chunkSource.getChunk(chunkX, chunkZ, false) ?: run { chunksMissing++; null } ?: continue
                for (rbe in renderableBlockEntities(level, chunk, beDispatcher)) {
                    val be = rbe.be
                    val box = rbe.box
                    seen++
                    val p = be.blockPos

                    if (onlyIn != null && !onlyIn.intersects(box)) { outRegion++; continue }
                    val dSq = if (exitBox != null) min(distanceSq(box, vPos), boxDistanceSq(box, exitBox)) else distanceSq(box, vPos)
                    if (dSq > radiusSq) {
                        outRadius++
                        if (dSq < nearestRejected) nearestRejected = dSq
                        continue
                    }
                    if (!frustum.isVisible(box)) { outFrustum++; continue }
                    drawn++

                    poseStack.pushPose()
                    poseStack.translate(p.x - vPos.x, p.y - vPos.y, p.z - vPos.z)
                    renderBlockEntity(beDispatcher, be, level, ctx.partial, poseStack, buffers)
                    poseStack.popPose()
                }
            }
        }

        if (debugBlockEntities) {
            LOGGER.info(
                "[portal-be] depth={} onlyIn={} vPos=({}, {}, {}) chunks={}x{} chunksOutFrustum={} chunksMissing={} " +
                    "seen={} outRegion={} outRadius={} (nearest {}) outFrustum={} drawn={}",
                depth, onlyIn,
                "%.1f".format(vPos.x), "%.1f".format(vPos.y), "%.1f".format(vPos.z),
                x1c - x0c + 1, z1c - z0c + 1, chunksOutFrustum, chunksMissing,
                seen, outRegion, outRadius,
                if (nearestRejected == Double.MAX_VALUE) "-" else "%.1f".format(sqrt(nearestRejected)),
                outFrustum, drawn
            )
        }

        if (onlyIn == null) {
            profiler.popPush("ship_block_entities")
            CrossDimShipRender.portalBlockEntities(level, vPos, frustum, BLOCK_ENTITY_RADIUS, ctx.partial, exitBox)
        }

        @Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
        beDispatcher.prepare(level, camera, mc.hitResult)
        profiler.popPush("flush")
        buffers.endBatch()
        profiler.pop()
    }

    private class RenderableBlockEntity(val be: BlockEntity, val box: AABB)

    private val renderableCache = IdentityHashMap<Level, Long2ObjectOpenHashMap<List<RenderableBlockEntity>>>()
    private var renderableFrame = Int.MIN_VALUE

    private fun renderableBlockEntities(
        level: Level, chunk: LevelChunk, dispatcher: BlockEntityRenderDispatcher,
    ): List<RenderableBlockEntity> {
        if (renderableFrame != frame) {
            renderableFrame = frame
            renderableCache.clear()
        }
        val perLevel = renderableCache.getOrPut(level) { Long2ObjectOpenHashMap() }
        val key = chunk.pos.toLong()
        perLevel.get(key)?.let { return it }
        val out = ArrayList<RenderableBlockEntity>()
        for (be in chunk.blockEntities.values) {
            if (dispatcher.getRenderer(be) == null) continue
            val p = be.blockPos
            out += RenderableBlockEntity(be, RopeSeamBounds.of(be) ?: AABB(
                p.x - 1.0, p.y - 1.0, p.z - 1.0,
                p.x + 2.0, p.y + 2.0, p.z + 2.0,
            ))
        }
        perLevel.put(key, out)
        return out
    }

    internal fun <E : BlockEntity> renderBlockEntity(
        dispatcher: BlockEntityRenderDispatcher, be: E, level: Level, partial: Float,
        poseStack: PoseStack, buffers: MultiBufferSource,
    ) {
        val renderer = dispatcher.getRenderer(be) ?: return
        if (!be.hasLevel() || !be.type.isValid(be.blockState)) return
        if (!renderer.shouldRender(be, Vec3.atCenterOf(be.blockPos))) return
        try {
            renderer.render(
                be, partial, poseStack, buffers,
                LevelRenderer.getLightColor(level, be.blockPos), OverlayTexture.NO_OVERLAY
            )
        } catch (t: Throwable) {
            LOGGER.error("[portal] block entity {} at {} failed to render", be.type, be.blockPos, t)
        }
    }

    private fun cullPoint(target: Vec3, vPos: Vec3, exitBox: AABB?): Vec3 {
        if (exitBox == null) return vPos
        val onExit = Vec3(
            target.x.coerceIn(exitBox.minX, exitBox.maxX),
            target.y.coerceIn(exitBox.minY, exitBox.maxY),
            target.z.coerceIn(exitBox.minZ, exitBox.maxZ),
        )
        return if (onExit.distanceToSqr(target) < vPos.distanceToSqr(target)) onExit else vPos
    }

    internal fun boxDistanceSq(a: AABB, b: AABB): Double {
        val dx = maxOf(b.minX - a.maxX, 0.0, a.minX - b.maxX)
        val dy = maxOf(b.minY - a.maxY, 0.0, a.minY - b.maxY)
        val dz = maxOf(b.minZ - a.maxZ, 0.0, a.minZ - b.maxZ)
        return dx * dx + dy * dy + dz * dz
    }

    private fun distanceSq(box: AABB, p: Vec3): Double {
        val dx = maxOf(box.minX - p.x, 0.0, p.x - box.maxX)
        val dy = maxOf(box.minY - p.y, 0.0, p.y - box.maxY)
        val dz = maxOf(box.minZ - p.z, 0.0, p.z - box.maxZ)
        return dx * dx + dy * dy + dz * dz
    }

    internal inline fun <T> withCameraAt(camera: Camera, pos: Vec3, view: Matrix4f, block: () -> T): T {
        val saved = CameraPose.save(camera)
        CameraPose.fromView(camera, pos, view)
        try {
            return block()
        } finally {
            CameraPose.restore(camera, saved)
        }
    }

    internal inline fun withIdentityModelView(block: () -> Unit) {
        val mv = RenderSystem.getModelViewStack()
        mv.pushMatrix()
        mv.identity()
        RenderSystem.applyModelViewMatrix()
        try {
            block()
        } finally {
            mv.popMatrix()
            RenderSystem.applyModelViewMatrix()
        }
    }

    private fun forceAlpha(restoreProjection: Matrix4f) {
        withIdentityModelView {
            setProjection(Matrix4f())

            RenderSystem.colorMask(false, false, false, true)
            RenderSystem.depthMask(false)
            RenderSystem.disableDepthTest()
            RenderSystem.disableBlend()
            RenderSystem.disableCull()
            RenderSystem.setShader { GameRenderer.getPositionShader() }
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f)

            val buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION)
            buf.addVertex(-1f, -1f, 0f)
            buf.addVertex(1f, -1f, 0f)
            buf.addVertex(1f, 1f, 0f)
            buf.addVertex(-1f, 1f, 0f)
            BufferUploader.drawWithShader(buf.buildOrThrow())

            RenderSystem.colorMask(true, true, true, true)
            RenderSystem.depthMask(true)
            RenderSystem.enableDepthTest()
            RenderSystem.enableCull()
        }
        setProjection(restoreProjection)
    }

    internal fun isWallPlane(plane: PortalPlane): Boolean {
        if (plane.oriented) return false
        val c = plane.center.get(plane.axis)
        return abs(c - round(c)) <= WALL_PLANE_EPS
    }

    @JvmRecord
    private data class OpenKey(val level: ClientLevel, val plane: PortalPlane, val positive: Boolean)

    private const val OPEN_MAX_SIDE = 64
    private val openCornersCache = HashMap<OpenKey, List<Vec3>>()
    private var openCornersFrame = -1

    internal fun openCorners(portal: PortalControllerBlockEntity?, plane: PortalPlane, eye: Vec3): List<Vec3> {
        if (portal == null || portal.isInfinite || portal.dynamicGeometry || portal.interpolateGeometry || !isWallPlane(plane)) {
            return plane.corners
        }
        val level = portal.level as? ClientLevel ?: return plane.corners
        if (openCornersFrame != frame) {
            openCornersFrame = frame
            openCornersCache.clear()
        }
        return openCornersCache.getOrPut(OpenKey(level, plane, plane.signedDistance(eye) > 0.0)) { findOpenCorners(level, plane, eye) }
    }

    private fun findOpenCorners(level: ClientLevel, plane: PortalPlane, eye: Vec3): List<Vec3> {
        val axis = plane.axis
        val [ua, va] = OTHER_AXES.getValue(axis)
        val box = plane.box
        var u0 = floor(box.min(ua) + CAP_BOUNDARY_EPS).toInt()
        var u1 = ceil(box.max(ua) - CAP_BOUNDARY_EPS).toInt()
        var v0 = floor(box.min(va) + CAP_BOUNDARY_EPS).toInt()
        var v1 = ceil(box.max(va) - CAP_BOUNDARY_EPS).toInt()
        if (u1 - u0 > OPEN_MAX_SIDE || v1 - v0 > OPEN_MAX_SIDE) return plane.corners

        // From inside of a block, its faces aren't there to cover the portal.
        val head = BlockPos.containing(eye)
        if (level.getBlockState(head).isSolidRender(level, head)) return plane.corners

        val at = plane.center.get(axis).roundToInt()
        val pos = IntArray(3)
        pos[axis.ordinal] = if (plane.signedDistance(eye) > 0.0) at else at - 1
        fun covered(u: Int, v: Int): Boolean {
            pos[ua.ordinal] = u
            pos[va.ordinal] = v
            val p = BlockPos(pos[0], pos[1], pos[2])
            val state = level.getBlockState(p)
            return state.renderShape == RenderShape.MODEL && state.isSolidRender(level, p)
        }

        val before = intArrayOf(u0, u1, v0, v1)
        while (u0 < u1 && (v0 until v1).all { covered(u0, it) }) u0++
        while (u0 < u1 && (v0 until v1).all { covered(u1 - 1, it) }) u1--
        while (v0 < v1 && (u0 until u1).all { covered(it, v0) }) v0++
        while (v0 < v1 && (u0 until u1).all { covered(it, v1 - 1) }) v1--
        if (u0 >= u1 || v0 >= v1 || before.contentEquals(intArrayOf(u0, u1, v0, v1))) return plane.corners

        fun fit(p: Vec3, a: Direction.Axis, low: Int, high: Int): Vec3 {
            val c = p.get(a)
            return p.with(a, max(low.toDouble(), min(high.toDouble(), c)))
        }
        return plane.corners.map { fit(fit(it, ua, u0, u1), va, v0, v1) }
    }

    private fun hasWallBacking(level: ClientLevel, plane: PortalPlane, cam: Vec3): Boolean {
        if (!isWallPlane(plane)) return false
        val d = plane.signedDistance(cam)
        if (abs(d) <= ON_PLANE_EPSILON) return false
        val behind = plane.normal.scale(-sign(d) * 0.01)
        val corners = plane.corners
        for (u in 0..2) for (v in 0..2) {
            val p = BlockPos.containing(bilerp(corners, 0.1 + u * 0.4, 0.1 + v * 0.4).add(behind))
            if (level.getBlockState(p).isSolidRender(level, p)) return true
        }
        return false
    }

    internal fun wallBacking(job: Job, cam: Vec3): Boolean {
        if (!isWallPlane(job.planeA)) return false
        val level = job.a?.level as? ClientLevel ?: return false
        return hasWallBacking(level, job.planeA, cam)
    }

    internal class WallDepth(
        val x: Double, val y: Double, val z: Double,
    ) {
        fun depth(ndcX: Double, ndcY: Double): Double = x * ndcX + y * ndcY + z
    }

    internal fun wallDepthPoly(poly: List<Vector3f>, view: View, job: Job, wallBacked: Boolean = wallBacking(job, view.pos)): List<Vector3f> {
        if (!isWallPlane(job.planeA)) return poly
        val open = openCorners(job.a, job.planeA, view.pos)
        val visible = if (open === job.planeA.corners) poly else projectQuad(
            jobCollector.clipBeyondExit(open, view), view.pos, view.view, view.projection, nearPlaneClip = view.depth > 0
        ) ?: poly
        return wallDepthPoly(visible, wallDepthCorrection(job.planeA, view.pos, Matrix4f(view.projection).mul(view.view),
            view.target.width, view.target.height, wallBacked))
    }

    internal fun wallDepthPoly(poly: List<Vector3f>, correction: WallDepth?): List<Vector3f> {
        if (correction == null) return poly
        return poly.map { v ->
            Vector3f(v.x, v.y, min(v.z, correction.depth(v.x.toDouble(), v.y.toDouble()).toFloat()))
        }
    }

    internal fun wallDepthCorrection(plane: PortalPlane, cam: Vec3, pv: Matrix4f, width: Int, height: Int, wallBacked: Boolean): WallDepth? {
        if (!isWallPlane(plane)) return null
        val d = plane.signedDistance(cam)
        if (abs(d) <= ON_PLANE_EPSILON) return null
        val n = plane.normal

        val most = min(if (wallBacked) WALL_BACKED_OUTSET else WALL_DEPTH_OUTSET, abs(d) * 0.25)
        val offset = min(most, max(WALL_OUTSET_MIN, abs(d) * WALL_OUTSET_PER_BLOCK)) * sign(d)
        val invT = Matrix4d(pv).invert().transpose()
        val a = invT.transform(Vector4d(n.x, n.y, n.z, d))
        val b = invT.transform(Vector4d(n.x, n.y, n.z, d - offset))

        if (abs(a.z) < 1e-10 || abs(b.z) < 1e-10) return null
        val ax = -a.x / a.z; val ay = -a.y / a.z; val az = -a.w / a.z
        val bx = -b.x / b.z; val by = -b.y / b.z; val bz = -b.w / b.z

        val slope = max(abs(ax) * 2.0 / max(1, width), abs(ay) * 2.0 / max(1, height))
        val margin = if (wallBacked) min(WALL_DEPTH_MAX_MARGIN, WALL_DEPTH_NDC_MARGIN + WALL_DEPTH_SLOPE_PIXELS * slope) else 0.0
        val z = bz - margin
        if (!ax.isFinite() || !ay.isFinite() || !az.isFinite() || !bx.isFinite() || !by.isFinite() || !z.isFinite()) return null
        return WallDepth(bx, by, z)
    }

    internal fun occlusionCorners(plane: PortalPlane, view: View): List<Vec3> =
        jobCollector.clipBeyondExit(plane.corners, view)

    internal fun projectQuad(
        corners: List<Vec3>, cam: Vec3, view: Matrix4f, projection: Matrix4f, nearPlaneClip: Boolean
    ): List<Vector3f>? {
        val poly = clipProjectedQuad(corners, cam, Matrix4f(projection).mul(view), nearPlaneClip)
        if (poly.size < 3) return null
        return poly.map { Vector3f(it.x / it.w, it.y / it.w, it.z / it.w) }
    }

    internal fun clipProjectedQuad(
        corners: List<Vec3>, cam: Vec3, pv: Matrix4f, nearPlaneClip: Boolean,
    ): List<Vector4f> {
        var poly: List<Vector4f> = corners.map {
            pv.transform(Vector4f((it.x - cam.x).toFloat(), (it.y - cam.y).toFloat(), (it.z - cam.z).toFloat(), 1f))
        }

        poly = if (nearPlaneClip) clipPolygon(poly) { it.z + it.w } else clipPolygon(poly) { it.w - 1e-4f }
        poly = clipPolygon(poly) { SCREEN_CLIP * it.w - it.x }
        poly = clipPolygon(poly) { SCREEN_CLIP * it.w + it.x }
        poly = clipPolygon(poly) { SCREEN_CLIP * it.w - it.y }
        return clipPolygon(poly) { SCREEN_CLIP * it.w + it.y }
    }

    private inline fun clipPolygon(poly: List<Vector4f>, distance: (Vector4f) -> Float): List<Vector4f> {
        if (poly.size < 3) return poly
        val out = ArrayList<Vector4f>(poly.size + 2)
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            val da = distance(a)
            val db = distance(b)
            if (da >= 0f) out.add(a)
            if ((da >= 0f) != (db >= 0f)) out.add(Vector4f(a).lerp(b, da / (da - db)))
        }
        return out
    }

    internal class SurfaceFog(
        val fog: Fog, val invPV: Matrix4f, val width: Int, val height: Int,
        val fadeStart: Float = 0f, val fadeEnd: Float = 0f,
        val coverage: PortalCoverage? = null,
        val missingColor: FloatArray? = null,
    )

    private fun infiniteSurfaceFog(
        ctx: Ctx, view: View, job: Job, eye: Vec3, destinationView: Matrix4f, destination: Fog?,
    ): SurfaceFog? {
        if (!portalFog || (irisMode && IrisCompat.planeFogMode == IrisCompat.PLANE_FOG_OFF)) return null

        val source = view.fog ?: frameFog ?: return fogOf(view)
        val range = min(PortalCoverage.MAX_BLOCKS, PortalTerrain.reachOf(view.depth + 1))
        val irisLimit = if (irisMode) IrisCompat.cullDistanceFor(view.depth + 1) else 0f
        val radius = if (irisLimit > 0f) min(range, irisLimit) else range

        val edge = radius - min(16f, radius * 0.25f)
        val end = if (source.end > 0f) min(source.end, edge) else edge
        val ramp = end - min(32f, end * 0.3f)
        val start = if (source.start < source.end) min(source.start, ramp) else ramp
        val fade = seeThroughOf(job)
        val hidden = if (fade != null) min(fade.hiddenBeyond, end) else 0f
        val solid = if (fade != null) min(fade.solidWithin, hidden * 0.75f) else 0f
        val color = source.color.copyOf().also { it[3] = if (fade != null) 0f else 1f }

        val inverse = Matrix4f(view.projection).mul(destinationView).invert()

        val coverage = if (job.planeB.axis == Direction.Axis.Y && abs(job.planeB.signedDistance(eye)) < end) {
            PortalCoverage.capture(ctx, eye, job.planeB.center.y, end)
        } else null

        return SurfaceFog(
            Fog(start, end, 0, color), inverse, view.target.width, view.target.height,
            fadeStart = solid, fadeEnd = hidden,
            coverage = coverage, missingColor = destination?.color,
        )
    }

    internal fun fogOf(view: View): SurfaceFog? {
        if (!portalFog) return null
        if (irisMode) return irisFogOf(view)
        val fog = view.fog ?: return null
        if (fog.recursive) return null

        val exitOffset = if (view.depth > 1 && view.foreign == 0 && view.via?.mirror == false) {
            view.exitPlane?.let { abs(it.signedDistance(view.pos)).toFloat() } ?: 0f
        } else 0f
        val loaded = Minecraft.getInstance().gameRenderer.renderDistance + exitOffset
        val end = min(fog.end, loaded)
        val start = min(fog.start, end - Mth.clamp(end / 10f, 4f, 64f))
        if (end <= start) return null

        val invPV = Matrix4f(view.projection).mul(view.view).invert()
        return SurfaceFog(Fog(start, end, fog.shape, fog.color), invPV, view.target.width, view.target.height)
    }

    private fun irisFogOf(view: View): SurfaceFog? {
        val mode = IrisCompat.planeFogMode
        if (mode == IrisCompat.PLANE_FOG_OFF) return null
        val distance = IrisCompat.planeFogDistance.takeIf { it > 0f }
            ?: (Minecraft.getInstance().options.effectiveRenderDistance * 16f).let {
                if (view.depth > 0) min(it, PortalTerrain.limit(it, 0f)) else it
            }
        val start = distance * IrisCompat.planeFogStart
        val end = distance * IrisCompat.planeFogEnd
        if (end <= start) return null

        val invPV = Matrix4f(view.projection).mul(view.view).invert()
        return if (mode == IrisCompat.PLANE_FOG_FADE) {
            SurfaceFog(Fog(start, end, 0, IRIS_NO_FOG_COLOR), invPV, view.target.width, view.target.height, start, end)
        } else {
            val color = view.fog?.color ?: RenderSystem.getShaderFogColor().copyOf()
            SurfaceFog(Fog(start, end, 0, color), invPV, view.target.width, view.target.height)
        }
    }

    private val IRIS_NO_FOG_COLOR = floatArrayOf(0f, 0f, 0f, 0f)

    internal fun composite(
        poly: List<Vector3f>, textureId: Int?, restoreProjection: Matrix4f, uvScale: Float = 0.5f,
        uvOffset: Float = 0.5f, fog: SurfaceFog? = null, writeDepth: Boolean = true, flipX: Boolean = false,
        uvOffsetX: Float = uvOffset, uvHorizontalScale: Float = uvScale, mask: PortalMaskProjection? = null,
    ) {
        val uvScaleX = if (flipX) -uvHorizontalScale else uvHorizontalScale
        withIdentityModelView {
            setProjection(Matrix4f())

            RenderSystem.enableDepthTest()
            RenderSystem.depthFunc(GL11.GL_LEQUAL)
            RenderSystem.depthMask(writeDepth)
            RenderSystem.colorMask(true, true, true, false)
            RenderSystem.disableBlend()
            RenderSystem.disableCull()

            GL11.glEnable(GL32.GL_DEPTH_CLAMP)

            if (mask != null) {
                if (textureId == null) PortalSurfaceProgram.solid(poly, mask, floatArrayOf(1f, 0f, 1f))
                else PortalSurfaceProgram.draw(poly, textureId, uvScaleX, uvScale, uvOffsetX, uvOffset, fog, mask = mask)
            } else if (textureId != null && fog != null && PortalSurfaceProgram.draw(poly, textureId, uvScaleX, uvScale, uvOffsetX, uvOffset, fog)) {
                // drawn with fog
            } else if (textureId != null) {
                val previousTexture = RenderSystem.getShaderTexture(0)
                RenderSystem.setShader { GameRenderer.getPositionTexShader() }
                RenderSystem.setShaderTexture(0, textureId)
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
                val buf =
                    Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_FAN, DefaultVertexFormat.POSITION_TEX)
                for (v in poly) buf.addVertex(v.x, v.y, v.z - PORTAL_NDC_DEPTH_BIAS)
                    .setUv(v.x * uvScaleX + uvOffsetX, v.y * uvScale + uvOffset)
                BufferUploader.drawWithShader(buf.buildOrThrow())
                RenderSystem.setShaderTexture(0, previousTexture)
            } else {
                RenderSystem.setShader { GameRenderer.getPositionShader() }
                RenderSystem.setShaderColor(1f, 0f, 1f, 1f)
                val buf = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_FAN, DefaultVertexFormat.POSITION)
                for (v in poly) buf.addVertex(v.x, v.y, v.z - PORTAL_NDC_DEPTH_BIAS)
                BufferUploader.drawWithShader(buf.buildOrThrow())
            }

            GL11.glDisable(GL32.GL_DEPTH_CLAMP)
            RenderSystem.depthMask(true)
            RenderSystem.colorMask(true, true, true, true)
            RenderSystem.enableCull()
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
            setProjection(restoreProjection)
        }
    }

    internal fun withFarScaled(projection: Matrix4f): Matrix4f {
        val near = 0.05f
        val far = Minecraft.getInstance().gameRenderer.depthFar
        val far2 = far * OBLIQUE_FAR_SCALE

        val a = -(far + near) / (far - near)
        val b = -2f * far * near / (far - near)
        val a2 = -(far2 + near) / (far2 - near)
        val b2 = -2f * far2 * near / (far2 - near)

        val alpha = b2 / b
        val beta = alpha * a - a2
        val remap = Matrix4f()
        remap.m22(alpha)
        remap.m32(beta)
        return remap.mul(projection)
    }

    internal fun obliqueProjection(projection: Matrix4f, view: Matrix4f, plane: PortalPlane, vPos: Vec3): Matrix4f? {
        val d = plane.signedDistance(vPos)
        if (abs(d) <= 1e-5) return null
        val side = sign(d)
        val n = plane.normal
        val p = PortalClip.nearPlanePoint(plane, d)

        val pv = Vector3f((p.x - vPos.x).toFloat(), (p.y - vPos.y).toFloat(), (p.z - vPos.z).toFloat())
        view.transformPosition(pv)
        val nv = Vector3f((-side * n.x).toFloat(), (-side * n.y).toFloat(), (-side * n.z).toFloat())
        view.transformDirection(nv)

        val c = Vector4f(nv.x, nv.y, nv.z, -nv.dot(pv))
        if (c.w >= 0f) return null

        val q = projection.invert(Matrix4f()).transform(Vector4f(sign(c.x), sign(c.y), 1f, 1f))
        val dot = c.dot(q)
        if (dot <= 1e-6f) return null

        val k = 2f / dot
        val m = Matrix4f(projection)
        m.m02(c.x * k - projection.m03())
        m.m12(c.y * k - projection.m13())
        m.m22(c.z * k - projection.m23())
        m.m32(c.w * k - projection.m33())
        return m
    }

    private class Cap(val pos: BlockPos, val state: BlockState, val face: Direction, val light: Int)

    private class CapLayer(val layer: Int, val face: Direction, val shift: Vec3, val onBoundary: Boolean)

    private class CapCache(val box: AABB, val frame: Int, val caps: List<Cap>)

    private val capCache = HashMap<Long, CapCache>()
    private const val CAP_REFRESH_FRAMES = 20
    private const val CAP_MAX_SIDE = 64
    private const val CAP_BOUNDARY_EPS = 1e-3
    private const val CAP_CLIP_INSET = 1e-4

    // Caps sit right behind the exit-plane clip (oblique near plane, or Iris's injected clip plane). The fixed
    // margin (CAP_CLIP_INSET + PortalClip's 1/16384 tolerance, ~1.6e-4 blocks) is smaller than float error in
    // eye/clip space once the view's camera is tens of blocks from the exit, which is the normal case for deep
    // recursion and stencil copies. Grow the inset with distance; at 1e-5 per block it stays far below a pixel.
    private const val CAP_CLIP_INSET_PER_BLOCK = 1e-5
    private val capRandom = RandomSource.create()

    private fun capLayer(plane: PortalPlane, cam: Vec3): CapLayer? {
        if (plane.oriented) return null
        val d = plane.signedDistance(cam)
        if (abs(d) <= 1e-5) return null
        val axis = plane.axis
        val towardCam = if (sign(d) * sign(plane.normal.get(axis)) > 0.0) 1 else -1
        val face = Direction.fromAxisAndDirection(
            axis, if (towardCam > 0) Direction.AxisDirection.POSITIVE else Direction.AxisDirection.NEGATIVE
        )
        val step = Vec3(face.stepX.toDouble(), face.stepY.toDouble(), face.stepZ.toDouble())

        val c = plane.center.get(axis)
        val r = c.roundToInt()
        if (abs(c - r) <= CAP_BOUNDARY_EPS && (r - c) * towardCam <= PortalClip.coplanarTolerance(d)) {
            val layer = if (towardCam > 0) r - 1 else r
            return CapLayer(layer, face, step.scale((c - r) * towardCam), onBoundary = true)
        }

        val layer = floor(c).toInt()
        val faceAt = if (towardCam > 0) layer + 1.0 else layer.toDouble()
        val shift = step.scale((c - faceAt) * towardCam)
        return CapLayer(layer, face, shift, onBoundary = false)
    }

    private fun collectCaps(level: ClientLevel, plane: PortalPlane, cl: CapLayer): List<Cap> {
        val axis = plane.axis
        val axes = OTHER_AXES.getValue(axis)
        val ua = axes[0]
        val va = axes[1]
        val b = plane.box
        val u0 = floor(b.min(ua)).toInt()
        val u1 = min(ceil(b.max(ua)).toInt(), u0 + CAP_MAX_SIDE)
        val v0 = floor(b.min(va)).toInt()
        val v1 = min(ceil(b.max(va)).toInt(), v0 + CAP_MAX_SIDE)

        val out = ArrayList<Cap>()
        val pc = IntArray(3)
        val light = OpeningLight(level, plane, ua, va, u0, u1, v0, v1) { u, v ->
            pc[axis.ordinal] = cl.layer; pc[ua.ordinal] = u; pc[va.ordinal] = v
            BlockPos(pc[0], pc[1], pc[2])
        }
        for (u in u0 until u1) for (v in v0 until v1) {
            pc[axis.ordinal] = cl.layer; pc[ua.ordinal] = u; pc[va.ordinal] = v
            val p = BlockPos(pc[0], pc[1], pc[2])
            val state = level.getBlockState(p)
            if (state.isAir || state.renderShape != RenderShape.MODEL) continue
            val front = p.relative(cl.face)

            if (cl.onBoundary) {
                if (Block.shouldRenderFace(state, level, p, cl.face, front)) continue
            } else {
                if (capParts(level, p, state).isEmpty()) continue
            }
            out += Cap(p, state, cl.face, capLight(level, light, u, v, p, state, cl.face))
        }
        return out
    }

    private class OpeningLight(
        private val level: ClientLevel, plane: PortalPlane, ua: Direction.Axis, va: Direction.Axis,
        private val u0: Int, u1: Int, private val v0: Int, v1: Int, private val cell: (u: Int, v: Int) -> BlockPos,
    ) {
        val frame = PortalRenderer.frame
        private val width = max(0, u1 - u0)
        private val height = max(0, v1 - v0)

        // For each spot, the index of the open spot that it gets its light from.
        private val source = IntArray(width * height) { -1 }
        private val lights = HashMap<Int, Int>()

        init {
            val center = plane.center
            val open = ArrayList<Int>()
            for (i in source.indices) {
                val pos = pos(i)
                if (!plane.containsLaterally(Vec3.atCenterOf(pos), 0.01)) continue
                if (!level.getBlockState(pos).isSolidRender(level, pos)) open += i
            }
            open.sortBy {
                val du = u0 + it % width + 0.5 - center.get(ua)
                val dv = v0 + it / width + 0.5 - center.get(va)
                du * du + dv * dv
            }

            for (i in open) source[i] = i
            val queue = ArrayDeque(open)
            while (queue.isNotEmpty()) {
                val i = queue.removeFirst()
                val x = i % width
                val y = i / width
                fun spread(to: Int) {
                    if (source[to] >= 0) return
                    source[to] = source[i]
                    queue.addLast(to)
                }
                if (x > 0) spread(i - 1)
                if (x < width - 1) spread(i + 1)
                if (y > 0) spread(i - width)
                if (y < height - 1) spread(i + width)
            }
        }

        private fun pos(i: Int): BlockPos = cell(u0 + i % width, v0 + i / width)

        fun at(u: Int, v: Int): Int? {
            val x = u - u0
            val y = v - v0
            if (x !in 0 until width || y !in 0 until height) return null
            val from = source[y * width + x]
            if (from < 0) return null
            return lights.getOrPut(from) { LevelRenderer.getLightColor(level, pos(from)) }
        }
    }

    private data class LightKey(val level: ClientLevel, val plane: PortalPlane, val positive: Boolean)

    private val openingLights = HashMap<LightKey, OpeningLight>()

    private fun capLight(
        level: ClientLevel, light: OpeningLight, u: Int, v: Int, pos: BlockPos, state: BlockState, face: Direction,
    ): Int {
        val packed = light.at(u, v) ?: outsideLight(level, pos.relative(face), face, face.axis)
        return LightTexture.pack(max(LightTexture.block(packed), state.lightEmission), LightTexture.sky(packed))
    }

    private fun outsideLight(level: ClientLevel, clipped: BlockPos, face: Direction, axis: Direction.Axis): Int {
        var block = 0
        var sky = 0
        fun take(p: BlockPos) {
            val l = LevelRenderer.getLightColor(level, p)
            block = max(block, LightTexture.block(l))
            sky = max(sky, LightTexture.sky(l))
        }
        take(clipped.relative(face))
        for (d in Direction.entries) if (d.axis != axis) take(clipped.relative(d))
        return LightTexture.pack(block, sky)
    }

    private fun capRenderType(state: BlockState): RenderType {
        val moving = ItemBlockRenderTypes.getMovingBlockRenderType(state)
        if (!irisMode) return moving
        return when (moving) {
            RenderType.translucent(), RenderType.tripwire() -> Sheets.translucentCullBlockSheet()
            RenderType.cutout(), RenderType.cutoutMipped() -> Sheets.cutoutBlockSheet()
            else -> Sheets.solidBlockSheet()
        }
    }

    internal fun capsEnabled(entry: PortalControllerBlockEntity?, exit: PortalControllerBlockEntity): Boolean {
        if (!clipCaps) return false

        val source = entry ?: run {
            PortalRouteClient.partner(exit) ?: return true
        }

        if (!source.interpolateGeometry && !exit.interpolateGeometry) return true
        val transform = source.transformTo(exit) ?: return true
        return PortalGeometryInterpolation.pairField(source, exit, transform) == null
    }

    // Caps get their own immediate buffer source. Minecraft's renderBuffers().bufferSource() can be replaced
    // (Iris swaps in a fully buffered source even with shaders off) whose per-type endBatch() defers drawing
    // until the next full flush. In stencil copies that flush only happens if the layer also draws entities,
    // so caps of deeper copies were drawn late, under another layer's stencil, or not at all.
    private val capBuffers by lazy { MultiBufferSource.immediate(ByteBufferBuilder(64 * 1024)) }

    @Suppress("UNUSED_PARAMETER")
    internal fun drawClipCaps(
        job: Job, vPos: Vec3, vView: Matrix4f, oblique: Matrix4f, bufs: MultiBufferSource.BufferSource,
    ) {
        if (!capsEnabled(job.a, job.b)) return
        applyViewState(vView, oblique)
        try {
            emitClipCaps(job.b, job.planeB, vPos, capBuffers, PoseStack())
        } finally {
            capBuffers.endBatch()
        }
    }

    private val FULL_BLOCK = AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    private val FULL_PARTS = listOf(FULL_BLOCK)

    private fun capParts(level: ClientLevel, pos: BlockPos, state: BlockState): List<AABB> = when {
        state.isAir || state.renderShape != RenderShape.MODEL -> emptyList()
        state.isSolidRender(level, pos) -> FULL_PARTS
        state.canOcclude() -> state.getShape(level, pos).toAabbs()
        else -> emptyList()
    }

    internal interface CapOutput {
        fun buffer(pos: BlockPos, state: BlockState): VertexConsumer
        fun finish()
    }

    private class CapBatches(private val bufs: MultiBufferSource.BufferSource) : CapOutput {
        private val used = HashSet<RenderType>()

        override fun buffer(pos: BlockPos, state: BlockState): VertexConsumer {
            val type = capRenderType(state)
            used += type
            return bufs.getBuffer(type)
        }

        override fun finish() {
            if (irisMode) {
                RenderSystem.enablePolygonOffset()
                RenderSystem.polygonOffset(0f, -4f)
            }
            try {
                for (type in used) bufs.endBatch(type)
            } finally {
                if (irisMode) {
                    RenderSystem.polygonOffset(0f, 0f)
                    RenderSystem.disablePolygonOffset()
                }
            }
        }
    }

    private fun emitCapSection(
        level: ClientLevel, pos: BlockPos, state: BlockState, section: List<Vec3>, face: Direction, normal: Vec3, inset: Double,
        cam: Vec3, out: CapOutput, pose: PoseStack, light: Int,
    ) {
        if (section.size < 3) return
        // From all corners: clipping can leave some on top of each other.
        var area = Vec3.ZERO
        for (i in 1 until section.lastIndex) {
            area = area.add(section[i].subtract(section[0]).cross(section[i + 1].subtract(section[0])))
        }
        if (area.lengthSqr() < 1e-16) return
        val polygon = if (area.dot(normal) < 0.0) section.asReversed() else section

        val axis = face.axis
        val [ua, va] = OTHER_AXES.getValue(axis)
        val mc = Minecraft.getInstance()
        val model = mc.blockRenderer.getBlockModel(state)

        capRandom.setSeed(state.getSeed(pos))

        val quad = model.getQuads(state, face, capRandom).firstOrNull()
        val sprite = quad?.sprite ?: model.particleIcon
        val tint = if (quad?.isTinted == true) mc.blockColors.getColor(state, level, pos, quad.tintIndex) else -1
        val shade = level.getShade(face, true)
        val red = (tint shr 16 and 255) / 255f * shade
        val green = (tint shr 8 and 255) / 255f * shade
        val blue = (tint and 255) / 255f * shade
        val consumer = out.buffer(pos, state)

        fun vertex(p: Vec3) {
            val relative = p.subtract(cam).subtract(normal.scale(inset))
            val su = (p.get(ua) - pos.get(ua)).toFloat().coerceIn(0f, 1f)
            val sv = (p.get(va) - pos.get(va)).toFloat().coerceIn(0f, 1f)
            consumer.addVertex(pose.last(), relative.x.toFloat(), relative.y.toFloat(), relative.z.toFloat())
                .setColor(red, green, blue, 1f)
                .setUv(sprite.u0 + (sprite.u1 - sprite.u0) * su, sprite.v0 + (sprite.v1 - sprite.v0) * sv)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                .setNormal(pose.last(), normal.x.toFloat(), normal.y.toFloat(), normal.z.toFloat())
        }

        for (i in 1 until polygon.lastIndex) {
            vertex(polygon[0]); vertex(polygon[i]); vertex(polygon[i + 1]); vertex(polygon[i + 1])
        }
    }

    private fun emitOrientedCaps(
        level: ClientLevel, plane: PortalPlane, cam: Vec3, out: CapOutput, pose: PoseStack,
    ) {
        val d = plane.signedDistance(cam)
        if (abs(d) < 1e-5) return
        val normal = plane.normal.scale(sign(d))
        val face = Direction.getNearest(normal.x.toFloat(), normal.y.toFloat(), normal.z.toFloat())
        val axis = face.axis
        val [ua, va] = OTHER_AXES.getValue(axis)
        val box = plane.quadBox
        val u0 = floor(box.min(ua)).toInt()
        val u1 = min(ceil(box.max(ua)).toInt(), u0 + CAP_MAX_SIDE)
        val v0 = floor(box.min(va)).toInt()
        val v1 = min(ceil(box.max(va)).toInt(), v0 + CAP_MAX_SIDE)
        val inset = max(CAP_CLIP_INSET, abs(d) * CAP_CLIP_INSET_PER_BLOCK)
        val c = plane.center
        val coordinates = IntArray(3)

        fun at(u: Double, v: Double): Double = c.get(axis) -
            (normal.get(ua) * (u - c.get(ua)) + normal.get(va) * (v - c.get(va))) / normal.get(axis)

        fun clip(poly: List<Vec3>, coordinate: Direction.Axis, boundary: Double, sign: Double): List<Vec3> {
            val result = ArrayList<Vec3>()
            for (i in poly.indices) {
                val a = poly[i]
                val b = poly[(i + 1) % poly.size]
                val da = (a.get(coordinate) - boundary) * sign
                val db = (b.get(coordinate) - boundary) * sign
                if (da >= 0.0) result.add(a)
                if ((da >= 0.0) != (db >= 0.0)) result.add(a.lerp(b, da / (da - db)))
            }
            return result
        }

        // Moving portals end up a rounding error away from the block face they stop at. Clipping there would drop random
        // parts of the caps, so the layer of blocks behind the plane is chosen directly.
        val boundary = round(c.get(axis))
        val flat = abs(normal.get(axis)) > 1.0 - 1e-9 && abs(c.get(axis) - boundary) < CAP_BOUNDARY_EPS
        val flatLayer = if (normal.get(axis) > 0.0) boundary.toInt() - 1 else boundary.toInt()

        val lightKey = LightKey(level, plane, d > 0.0)
        val light = openingLights[lightKey]?.takeIf { frame - it.frame < CAP_REFRESH_FRAMES } ?: OpeningLight(
            level, plane, ua, va, u0, u1, v0, v1
        ) { u, v ->
            val spot = IntArray(3)
            val behind = at(u + 0.5, v + 0.5) - 1e-3 * sign(normal.get(axis))
            spot[axis.ordinal] = if (flat) flatLayer else floor(behind).toInt()
            spot[ua.ordinal] = u
            spot[va.ordinal] = v
            BlockPos(spot[0], spot[1], spot[2])
        }.also {
            openingLights.values.removeIf { old -> frame - old.frame >= CAP_REFRESH_FRAMES }
            openingLights[lightKey] = it
        }

        for (u in u0 until u1) for (v in v0 until v1) {
            val depths = listOf(at(u.toDouble(), v.toDouble()), at(u + 1.0, v.toDouble()),
                at(u.toDouble(), v + 1.0), at(u + 1.0, v + 1.0))
            val first = if (flat) flatLayer else floor(depths.min() - CAP_BOUNDARY_EPS).toInt()
            val last = if (flat) flatLayer else floor(depths.max() + CAP_BOUNDARY_EPS).toInt()
            coordinates[ua.ordinal] = u
            coordinates[va.ordinal] = v
            var tile = clip(plane.corners, ua, u.toDouble(), 1.0)
            tile = clip(tile, ua, u + 1.0, -1.0)
            tile = clip(tile, va, v.toDouble(), 1.0)
            tile = clip(tile, va, v + 1.0, -1.0)
            if (tile.size < 3) continue

            for (w in first..last) {
                coordinates[axis.ordinal] = w

                val pos = BlockPos(coordinates[0], coordinates[1], coordinates[2])
                val state = level.getBlockState(pos)

                for (part in capParts(level, pos, state)) {
                    var polygon = tile
                    if (part !== FULL_BLOCK) {
                        polygon = clip(polygon, ua, u + part.min(ua), 1.0)
                        polygon = clip(polygon, ua, u + part.max(ua), -1.0)
                        polygon = clip(polygon, va, v + part.min(va), 1.0)
                        polygon = clip(polygon, va, v + part.max(va), -1.0)
                    }
                    if (flat) {
                        val touches = if (normal.get(axis) > 0.0) part.max(axis) > 1.0 - CAP_BOUNDARY_EPS
                        else part.min(axis) < CAP_BOUNDARY_EPS
                        if (!touches) continue
                    } else {
                        polygon = clip(polygon, axis, w + part.min(axis), 1.0)
                        polygon = clip(polygon, axis, w + part.max(axis), -1.0)
                    }
                    emitCapSection(level, pos, state, polygon, face, normal, inset, cam, out, pose,
                        capLight(level, light, u, v, pos, state, face))
                }
            }
        }

        out.finish()
    }

    private fun emitPartialCap(
        level: ClientLevel, plane: PortalPlane, cap: Cap, inset: Double, cam: Vec3, out: CapOutput, pose: PoseStack,
    ) {
        val axis = cap.face.axis
        val [ua, va] = OTHER_AXES.getValue(axis)
        val at = plane.center.get(axis)
        val normal = Vec3(cap.face.stepX.toDouble(), cap.face.stepY.toDouble(), cap.face.stepZ.toDouble())
        for (part in capParts(level, cap.pos, cap.state)) {
            val box = part.move(cap.pos)
            if (at <= box.min(axis) || at >= box.max(axis)) continue
            fun corner(u: Double, v: Double) = Vec3.ZERO.with(axis, at).with(ua, u).with(va, v)
            emitCapSection(level, cap.pos, cap.state, listOf(corner(box.min(ua), box.min(va)), corner(box.max(ua), box.min(va)),
                corner(box.max(ua), box.max(va)), corner(box.min(ua), box.max(va))), cap.face, normal, inset, cam, out, pose,
                cap.light)
        }
    }

    internal fun emitClipCaps(
        owner: PortalControllerBlockEntity, plane: PortalPlane, cam: Vec3,
        bufs: MultiBufferSource.BufferSource, pose: PoseStack,
    ) = emitClipCaps(owner, plane, cam, CapBatches(bufs), pose)

    internal fun emitClipCaps(
        owner: PortalControllerBlockEntity, plane: PortalPlane, cam: Vec3, out: CapOutput, pose: PoseStack,
    ) {
        if (!capsEnabled(null, owner)) return
        val level = owner.level as? ClientLevel ?: return

        if (plane.oriented) {
            emitOrientedCaps(level, plane, cam, out, pose)
            return
        }

        val cl = capLayer(plane, cam) ?: return

        val key = ((portalKey(owner) * 31 + cl.layer) * 2 + (if (cl.face.axisDirection.step > 0) 1 else 0)) * 2 +
            (if (cl.onBoundary) 1 else 0)
        val cached = capCache[key]
        val caps = if (cached != null &&
            frame - cached.frame < CAP_REFRESH_FRAMES && cached.box == plane.box) {
            cached.caps
        } else {
            collectCaps(level, plane, cl).also {
                capCache[key] = CapCache(plane.box, frame, it)
                if (capCache.size > 64) capCache.entries.removeIf { e -> frame - e.value.frame > CAP_REFRESH_FRAMES * 4 }
            }
        }
        if (caps.isEmpty()) return

        val mc = Minecraft.getInstance()

        val inset = max(CAP_CLIP_INSET, abs(plane.signedDistance(cam)) * CAP_CLIP_INSET_PER_BLOCK)
        for (cap in caps) {
            if (level.getBlockState(cap.pos) != cap.state) continue
            if (cl.onBoundary && Block.shouldRenderFace(cap.state, level, cap.pos, cap.face, cap.pos.relative(cap.face))) continue

            if (!cl.onBoundary && !cap.state.isSolidRender(level, cap.pos)) {
                emitPartialCap(level, plane, cap, inset, cam, out, pose)
                continue
            }

            val model = mc.blockRenderer.getBlockModel(cap.state)
            capRandom.setSeed(cap.state.getSeed(cap.pos))
            val quads = model.getQuads(cap.state, cap.face, capRandom)

            if (quads.isEmpty()) continue
            val consumer = out.buffer(cap.pos, cap.state)

            pose.pushPose()

            pose.translate(
                cap.pos.x - cam.x + cl.shift.x - cl.face.stepX * inset,
                cap.pos.y - cam.y + cl.shift.y - cl.face.stepY * inset,
                cap.pos.z - cam.z + cl.shift.z - cl.face.stepZ * inset,
            )

            for (q in quads) {
                var r = 1f; var g = 1f; var b = 1f
                if (q.isTinted) {
                    val col = mc.blockColors.getColor(cap.state, level, cap.pos, q.tintIndex)
                    r = (col shr 16 and 255) / 255f
                    g = (col shr 8 and 255) / 255f
                    b = (col and 255) / 255f
                }
                val shade = level.getShade(q.direction, q.isShade)
                consumer.putBulkData(pose.last(), q, r * shade, g * shade, b * shade, 1f, cap.light, OverlayTexture.NO_OVERLAY)
            }
            pose.popPose()
        }

        out.finish()
    }

    internal fun setProjection(m: Matrix4f) = RenderSystem.setProjectionMatrix(m, VertexSorting.DISTANCE_TO_ORIGIN)
}
