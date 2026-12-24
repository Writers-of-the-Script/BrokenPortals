package dev.dominiklol.brokenportals.impl.client.compat.sable

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexFormat
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.mixinhelpers.sublevel_render.vanilla.VanillaSubLevelBlockEntityRenderer
import dev.ryanhcode.sable.render.sky_light_shadow.SableSkyLightShadows
import dev.ryanhcode.sable.sublevel.ClientSubLevel
import dev.ryanhcode.sable.sublevel.render.dispatcher.ReachAroundSubLevelRenderDispatcher
import dev.ryanhcode.sable.sublevel.render.dispatcher.SubLevelRenderDispatcher
import dev.ryanhcode.sable.sublevel.render.dispatcher.VanillaSubLevelRenderDispatcher
import dev.ryanhcode.sable.sublevel.render.vanilla.VanillaSingleSubLevelRenderData
import foundry.veil.api.client.render.VeilRenderBridge
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.RenderBuffers
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.ShaderInstance
import net.minecraft.client.renderer.chunk.RenderRegionCache
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.server.level.BlockDestructionProgress
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import org.joml.Matrix4f
import org.slf4j.LoggerFactory
import java.lang.reflect.Field
import java.util.*

object CrossDimShipRender {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    @JvmStatic
    fun afterLayer(
        level: ClientLevel?, layer: RenderType, shader: ShaderInstance,
        x: Double, y: Double, z: Double, modelView: Matrix4f, projection: Matrix4f,
    ) {
        if (!loaded || level == null || SubLevelStraddleClient.isEmpty()) return
        Impl.draw(level, layer, x, y, z, modelView, projection) { shader }
    }

    @JvmStatic
    fun afterSodiumLayer(
        level: ClientLevel?, layer: RenderType, modelView: Matrix4f, projection: Matrix4f, x: Double, y: Double, z: Double,
    ) {
        if (!loaded || level == null || SubLevelStraddleClient.isEmpty()) return
        Impl.draw(level, layer, x, y, z, modelView, projection) {
            layer.setupRenderState()
            val shader = RenderSystem.getShader() ?: run {
                layer.clearRenderState()
                return@draw null
            }
            shader.setDefaultUniforms(VertexFormat.Mode.QUADS, Matrix4f(modelView), Matrix4f(projection), Minecraft.getInstance().window)
            shader.apply()
            shader
        }?.let { shader ->
            shader.clear()
            layer.clearRenderState()
        }
    }

    @JvmStatic
    fun mainBlockEntities(level: ClientLevel?, camera: Camera, renderBuffers: RenderBuffers, partialTick: Float) {
        if (!loaded || level == null || SubLevelStraddleClient.isEmpty()) return
        Impl.foreignBlockEntities(level, camera.position, renderBuffers, partialTick)
    }

    @JvmStatic
    fun portalBlockEntities(
        level: ClientLevel, camera: Vec3, frustum: Frustum, radius: Double, partialTick: Float, near: AABB? = null,
    ) {
        if (!loaded) return
        val buffers = Minecraft.getInstance().renderBuffers()
        Impl.ownBlockEntities(level, camera, frustum, radius, buffers, partialTick, near)
        if (!SubLevelStraddleClient.isEmpty()) Impl.foreignBlockEntities(level, camera, buffers, partialTick)
    }

    @JvmStatic
    fun frame() {
        Impl.frameCounter++
    }

    @JvmStatic
    fun compileShips(level: ClientLevel, camera: Camera) {
        if (!loaded) return
        Impl.compile(level, camera)
    }

    @JvmStatic
    fun tickShips(level: ClientLevel) {
        if (!loaded) return
        Impl.tickShips(level)
    }

    @JvmStatic
    fun <T> withSectionLevel(level: ClientLevel, block: () -> T): T =
        if (!loaded) block() else Impl.withSectionLevel(level, block)

    @Suppress("UnstableApiUsage")
    private object Impl {
        private val LOG = LoggerFactory.getLogger("Portal/CrossDimShips")

        private val compiledAt = WeakHashMap<ClientLevel, Long>()
        private val failed = HashSet<UUID>()

        var frameCounter = 0L

        private val everything by lazy {
            val box = 1.0e7f
            Frustum(Matrix4f(), Matrix4f().setOrtho(-box, box, -box, box, -box, box))
        }

        private val reachAroundSections: Field? by lazy {
            runCatching {
                ReachAroundSubLevelRenderDispatcher::class.java.getDeclaredField("sectionRenderDispatcher").apply { isAccessible = true }
            }.onFailure { LOG.warn("Can't reach Sable's section dispatcher; ships in other dimensions may build wrong", it) }.getOrNull()
        }

        private val sectionLevel: Field? by lazy {
            runCatching {
                SectionRenderDispatcher::class.java.getDeclaredField("level").apply { isAccessible = true }
            }.onFailure { LOG.warn("Can't read the section dispatcher's level", it) }.getOrNull()
        }

        fun <T> withSectionLevel(level: ClientLevel, block: () -> T): T {
            val sections = (SubLevelRenderDispatcher.get() as? ReachAroundSubLevelRenderDispatcher)
                ?.let { reachAroundSections?.get(it) as? SectionRenderDispatcher }
            val before = sections?.let { sectionLevel?.get(it) as? ClientLevel }
            if (sections != null && before !== level) sections.setLevel(level)
            try {
                return block()
            } finally {
                // a dispatcher created inside block() starts on level; leave it on the main level if there is one
                val now = (SubLevelRenderDispatcher.get() as? ReachAroundSubLevelRenderDispatcher)
                    ?.let { reachAroundSections?.get(it) as? SectionRenderDispatcher }
                val back = before ?: Minecraft.getInstance().level.takeIf { it !== level }
                if (now != null && back != null && (sectionLevel?.get(now) as? ClientLevel) !== back) now.setLevel(back)
            }
        }

        fun tickShips(level: ClientLevel) {
            val container = SubLevelContainer.getContainer(level) ?: return
            if (container.allSubLevels.isEmpty()) return
            container.tick()
        }

        fun compile(level: ClientLevel, camera: Camera) {
            val mc = Minecraft.getInstance()
            val frame = frameCounter
            if (compiledAt[level] == frame) return
            compiledAt[level] = frame
            val subs = SubLevelContainer.getContainer(level)?.allSubLevels ?: return
            if (subs.isEmpty()) return
            val cache = RenderRegionCache()
            val priority = mc.options.prioritizeChunkUpdates().get()
            withSectionLevel(level) {
                for (sub in subs) {
                    if (sub.isRemoved) continue
                    try {
                        sub.renderData?.compileSections(priority, cache, camera)
                    } catch (t: Throwable) {
                        if (failed.add(sub.uniqueId)) LOG.warn("Compiling ship {} failed", sub.uniqueId, t)
                    }
                }
            }
        }

        @Suppress("UNCHECKED_CAST")
        private val singleBlockLayers: Field? by lazy {
            runCatching {
                VanillaSubLevelRenderDispatcher::class.java.getDeclaredField("singleBlockLayers").apply { isAccessible = true }
            }.getOrNull()
        }

        @Suppress("UNCHECKED_CAST")
        private fun queueOf(dispatcher: SubLevelRenderDispatcher): MutableSet<RenderType>? =
            if (dispatcher is VanillaSubLevelRenderDispatcher) singleBlockLayers?.get(dispatcher) as? MutableSet<RenderType> else null

        private fun isSingle(sub: ClientSubLevel) = sub.renderData is VanillaSingleSubLevelRenderData

        fun draw(
            level: ClientLevel, layer: RenderType, x: Double, y: Double, z: Double,
            modelView: Matrix4f, projection: Matrix4f, shader: () -> ShaderInstance?,
        ): ShaderInstance? {
            val foreign = SubLevelStraddleClient.foreignFor(level)
            if (foreign.isEmpty()) return null
            val mc = Minecraft.getInstance()

            for (f in foreign) compile(f.sub.level, mc.gameRenderer.mainCamera)
            val program = shader() ?: return null
            val dispatcher = SubLevelRenderDispatcher.get()
            val partial = mc.timer.getGameTimeDeltaPartialTick(false)
            val spectator = mc.player?.isSpectator == true
            val cull = VeilRenderBridge.create(everything.also { it.prepare(x, y, z) })

            val shadows = SableSkyLightShadows.isEnabled()
            if (shadows) SableSkyLightShadows.setIsEnabled(false)
            SubLevelStraddleClient.foreignPass = true
            var singles: MutableList<SubLevelStraddleClient.Foreign>? = null
            try {
                for (f in foreign) {
                    // single-block ships go through Sable's after-sections queue; drawn below, on their own
                    if (isSingle(f.sub)) {
                        (singles ?: ArrayList<SubLevelStraddleClient.Foreign>(1).also { singles = it }) += f
                        continue
                    }
                    val one = listOf(f.sub)
                    SubLevelStraddleClient.drawForeign(f.sub, f.view) {
                        dispatcher.updateCulling(one, x, y, z, cull, spectator)
                        SubLevelClip.begin(f.view.image, x, y, z, modelView, projection)
                        try {
                            dispatcher.renderSectionLayer(one, layer, program, x, y, z, Matrix4f(modelView), Matrix4f(projection), partial)
                        } finally {
                            SubLevelClip.end()
                        }
                    }
                }
                singles?.let { drawSingles(it, dispatcher, layer, x, y, z, modelView, projection, partial) }
            } finally {
                SubLevelStraddleClient.foreignPass = false
                if (shadows) SableSkyLightShadows.setIsEnabled(true)
            }
            // drawSingles set up and cleared its own state; the caller's shader needs binding again
            if (singles != null) program.apply()
            return program
        }

        private fun drawSingles(
            singles: List<SubLevelStraddleClient.Foreign>, dispatcher: SubLevelRenderDispatcher, layer: RenderType,
            x: Double, y: Double, z: Double, modelView: Matrix4f, projection: Matrix4f, partial: Float,
        ) {
            val queue = queueOf(dispatcher) ?: return
            val keep = LinkedHashSet(queue)
            val stack = RenderSystem.getModelViewStack()
            stack.pushMatrix()
            stack.identity()
            RenderSystem.applyModelViewMatrix()
            try {
                for (f in singles) {
                    val one = listOf(f.sub)
                    SubLevelStraddleClient.drawForeign(f.sub, f.view) {
                        queue.clear()
                        queue.add(layer)
                        SubLevelClip.begin(f.view.image, x, y, z, modelView, projection)
                        try {
                            dispatcher.renderAfterSections(one, x, y, z, Matrix4f(modelView), Matrix4f(projection), partial)
                        } finally {
                            SubLevelClip.end()
                        }
                    }
                }
            } finally {
                stack.popMatrix()
                RenderSystem.applyModelViewMatrix()
                queue.clear()
                queue.addAll(keep)
            }
        }

        private val noDestruction = Long2ObjectOpenHashMap<SortedSet<BlockDestructionProgress>>()

        private var warnedOwn = false
        private var warnedForeign = false

        private var beRenderer: VanillaSubLevelBlockEntityRenderer? = null
        private var beRendererBuffers: RenderBuffers? = null

        private fun beRenderer(buffers: RenderBuffers): VanillaSubLevelBlockEntityRenderer {
            val mc = Minecraft.getInstance()
            beRenderer?.let { if (beRendererBuffers === buffers && it.blockEntityRenderDispatcher === mc.blockEntityRenderDispatcher) return it }
            return VanillaSubLevelBlockEntityRenderer(mc.blockEntityRenderDispatcher, buffers, noDestruction).also {
                beRenderer = it
                beRendererBuffers = buffers
            }
        }

        fun ownBlockEntities(
            level: ClientLevel, camera: Vec3, frustum: Frustum, radius: Double, buffers: RenderBuffers, partialTick: Float,
            near: AABB? = null,
        ) {
            val subs = SubLevelContainer.getContainer(level)?.allSubLevels ?: return
            if (subs.isEmpty()) return
            val r2 = radius * radius
            var list: MutableList<ClientSubLevel>? = null
            for (sub in subs) {
                if (sub.isRemoved || sub.renderData == null) continue
                val b = sub.boundingBox()
                val box = AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ())
                val tooFar = box.distanceToSqr(camera) > r2 && (near == null || boxGap(box, near) > r2)
                if (tooFar || !frustum.isVisible(box)) continue
                (list ?: ArrayList<ClientSubLevel>().also { list = it }) += sub
            }
            val visible = list ?: return
            try {
                SubLevelRenderDispatcher.get().renderBlockEntities(visible, beRenderer(buffers), camera.x, camera.y, camera.z, partialTick)
            } catch (t: Throwable) {
                if (!warnedOwn) LOG.warn("Drawing ship block entities in a portal view failed", t)
                warnedOwn = true
            }
        }

        private fun boxGap(a: AABB, b: AABB): Double {
            val dx = maxOf(b.minX - a.maxX, 0.0, a.minX - b.maxX)
            val dy = maxOf(b.minY - a.maxY, 0.0, a.minY - b.maxY)
            val dz = maxOf(b.minZ - a.maxZ, 0.0, a.minZ - b.maxZ)
            return dx * dx + dy * dy + dz * dz
        }

        fun foreignBlockEntities(level: ClientLevel, camera: Vec3, buffers: RenderBuffers, partialTick: Float) {
            val foreign = SubLevelStraddleClient.foreignFor(level)
            if (foreign.isEmpty()) return
            val dispatcher = SubLevelRenderDispatcher.get()
            val inner = beRenderer(buffers)
            SubLevelStraddleClient.foreignPass = true
            try {
                for (f in foreign) {
                    if (f.sub.renderData == null) continue
                    val one = listOf(f.sub)
                    val real = Pose3d(f.sub.renderPose())
                    val side = SubLevelStraddleClient.blockEntitySide(inner, real, listOf(f.view), f.view)
                    SubLevelStraddleClient.drawForeign(f.sub, f.view) {
                        dispatcher.renderBlockEntities(one, side, camera.x, camera.y, camera.z, partialTick)
                    }
                }
            } catch (t: Throwable) {
                if (!warnedForeign) LOG.warn("Drawing other-dimension ship block entities failed", t)
                warnedForeign = true
            } finally {
                SubLevelStraddleClient.foreignPass = false
            }
        }
    }
}
