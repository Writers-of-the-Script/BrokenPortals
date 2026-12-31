package dev.dominiklol.brokenportals.impl.client.renderer.trace

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisCompat
import dev.dominiklol.brokenportals.impl.client.handling.PortalEntityCrossing
import dev.dominiklol.brokenportals.impl.client.renderer.PortalJobCollector.PairInfo
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.Ctx
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.Fog
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.Job
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.View
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.DimensionSpecialEffects
import net.minecraft.client.renderer.ItemBlockRenderTypes
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.resources.model.BakedModel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix3d
import org.joml.Matrix4d
import org.joml.Vector3d
import org.joml.Vector3f
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL30
import org.lwjgl.opengl.GL31
import org.lwjgl.opengl.GL32
import java.lang.reflect.Method
import java.util.IdentityHashMap
import java.util.concurrent.CompletableFuture
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal object PortalTracer {
    @JvmField
    var enabled = true

    @JvmField
    var firstDepth = 1

    @JvmField
    var maxHops = 32

    @JvmField
    var maxSteps = 384

    @JvmField
    var maxRegionSize = 80

    @JvmField
    var regionMargin = 28

    @JvmField
    var maxPortals = 64

    @JvmField
    var maxQuads = 300_000

    @JvmField
    var firstBuildMillis = 4.0

    @JvmField
    var rebuildMillis = 1.5

    @JvmField
    var rebuildCooldownMillis = 250L

    @JvmField
    var objects = true

    @JvmField
    var maxObjects = 400

    @JvmField
    var maxObjectQuads = 60_000

    @JvmField
    var blockEntityInterval = 3

    @JvmField
    var withShaderPacks = true

    private const val MAX_SCENES = 4
    private const val MIN_MARGIN = 10
    private const val UNUSED_FRAMES = 1200
    private const val UNUSED_ROOT_FRAMES = 600
    private const val FAILED_COOLDOWN_MILLIS = 10_000L
    private const val FAR_FOG = 1e7f

    private const val CAP_DISTANCE = 100.0

    private val REACHES = doubleArrayOf(40.0, 16.0, 4.0)
    private val MARGINS = intArrayOf(28, 16, MIN_MARGIN)

    private val logger = LogUtils.getLogger()
    private val scenes = ArrayList<Scene>()
    private var frame = 0
    private val capture = ObjectCapture()
    private val atlas = ObjectAtlas()
    private class CopiedBlockEntity(val source: BlockEntity, val mesh: ObjectMesh)
    private var blockEntities = HashMap<BlockPos, CopiedBlockEntity>()
    private var objectsFailed = false

    private data class Exit(val portal: Long, val side: Int)

    /** Why the last portal could not be traced, for debugSkips. */
    private var miss = ""

    private class Scene(val level: ClientLevel) {
        val roots = LinkedHashMap<Exit, PortalControllerBlockEntity>()
        val rootUsed = HashMap<Exit, Int>()
        var gpu: GpuScene? = null
        var build: Build? = null
        var dirty = true
        var failed = false
        var finishedAt = 0L
        var lastUsed = 0
        var checkedPairs: List<PairInfo>? = null

        var shrink = 0

        fun refreshRoots() {
            for ([exit, portal] in roots.entries.toList()) {
                if (!portal.isRemoved) continue
                val current = level.getBlockEntity(BlockPos.of(exit.portal)) as? PortalControllerBlockEntity
                if (current == null) roots.remove(exit) else roots[exit] = current
            }
        }

        fun dropOldRoots() {
            val old = roots.keys.filter { frame - (rootUsed[it] ?: 0) > UNUSED_ROOT_FRAMES }
            if (old.isEmpty() || old.size == roots.size) return
            roots.keys.removeAll(old.toSet())
            rootUsed.keys.retainAll(roots.keys)
            if (shrink > 0) shrink--
        }

        fun covers(p: Vec3): Boolean {
            val gpu = gpu ?: return roots.values.any { it.portalPlane.quadBox.inflate(REACHES[1]).contains(p) }
            return gpu.regions.any { it.depthOf(p.x, p.y, p.z) > MIN_MARGIN * 0.5 }
        }

        fun close() {
            gpu?.close()
            gpu = null
            build = null
        }
    }

    fun beginFrame(level: ClientLevel) {
        frame++
        if (scenes.isEmpty()) return

        val it = scenes.iterator()
        while (it.hasNext()) {
            val scene = it.next()
            if (scene.level !== level || frame - scene.lastUsed > UNUSED_FRAMES) {
                scene.close()
                it.remove()
            }
        }

        val now = Util.getMillis()
        for (scene in scenes.sortedBy { it.gpu != null }) {
            if (frame - scene.lastUsed > 2) continue
            checkLinks(scene)

            var build = scene.build
            if (build == null) {
                val cooldown = if (scene.failed) FAILED_COOLDOWN_MILLIS else rebuildCooldownMillis
                if (!scene.dirty || now - scene.finishedAt < cooldown) continue
                scene.refreshRoots()
                scene.dropOldRoots()
                if (scene.roots.isEmpty()) continue
                scene.dirty = false
                scene.failed = false
                build = Build(scene.level, LinkedHashMap(scene.roots), scene.shrink)
                scene.build = build
            }

            val millis = if (scene.gpu == null) firstBuildMillis else rebuildMillis

            try {
                if (!build.advance(System.nanoTime() + (millis * 1e6).toLong())) break

                val next = build.finish()

                if (next != null) {
                    scene.gpu?.close()
                    scene.gpu = next
                } else if (scene.shrink < REACHES.lastIndex) {
                    scene.shrink++
                    scene.dirty = true
                    logger.info("[portal] deep view is too big, trying a smaller area ({} of {})", scene.shrink, REACHES.lastIndex)
                } else {
                    scene.failed = true
                    logger.warn("[portal] deep view is too big even for the smallest area, keeping the last one")
                }
            } catch (e: Exception) {
                logger.error("[portal] could not prepare the deep view", e)
                scene.failed = true
            }

            scene.build = null
            scene.finishedAt = now
            break
        }
    }

    private fun checkLinks(scene: Scene) {
        val pairs = PortalRenderer.pairs(scene.level)
        if (pairs === scene.checkedPairs) return
        scene.checkedPairs = pairs
        val gpu = scene.gpu ?: return
        if (links(discover(pairs, scene.roots.values, REACHES[scene.shrink])) != gpu.links) scene.dirty = true
    }

    fun sectionChanged(level: ClientLevel, sx: Int, sy: Int, sz: Int) {
        for (scene in scenes) {
            if (scene.dirty || scene.level !== level) continue
            if (scene.touches { it.touchesSection(sx, sy, sz) }) scene.dirty = true
        }
    }

    fun columnChanged(level: ClientLevel, x: Int, z: Int) {
        for (scene in scenes) {
            if (scene.dirty || scene.level !== level) continue
            if (scene.touches { it.touchesSection(x, floorSection(it.y), z) }) scene.dirty = true
        }
    }

    private fun floorSection(y: Int) = y shr 4

    private inline fun Scene.touches(test: (TraceRegion) -> Boolean): Boolean =
        gpu?.regions?.any(test) == true || build?.regions?.any(test) == true || failed

    fun allChanged(level: ClientLevel) {
        for (scene in scenes) if (scene.level === level) scene.dirty = true
        blockEntities.clear()
        atlas.reset()
        objectsFailed = false
    }

    fun forget(level: ClientLevel) {
        val it = scenes.iterator()
        while (it.hasNext()) {
            val scene = it.next()
            if (scene.level === level) {
                scene.close()
                it.remove()
            }
        }
    }

    private fun drawable(p: PairInfo) = p.available && p.a.shouldRender && p.a.apertureMask == null && !p.a.isInfinite &&
        fits(p.planeA)

    private fun fits(plane: PortalPlane): Boolean {
        val b = plane.quadBox
        return max(b.xsize, max(b.ysize, b.zsize)) <= maxRegionSize - 2 * MIN_MARGIN
    }

    fun active(): Boolean = enabled && !PortalTraceProgram.failed && (withShaderPacks || !PortalRenderer.irisMode)

    fun wants(ctx: Ctx, view: View, job: Job): Boolean = view.depth >= firstDepth && traceable(ctx, view, job)

    private fun traceable(ctx: Ctx, view: View, job: Job): Boolean {
        val a = job.a ?: return false
        return active() && (view.deepView || a.deepView) && supported(job) &&
            view.foreign == 0 && (ctx.world == null || ctx.world.isHome)
    }

    private fun supported(job: Job): Boolean {
        val a = job.a ?: return false
        return job.world == null && a.apertureMask == null && !a.isInfinite && fits(job.planeA) && fits(job.planeB) &&
            PortalRenderer.geometryTwist(job) == null
    }

    fun readyAtRoot(level: ClientLevel, eye: Vec3, job: Job): Boolean =
        enabled && withShaderPacks && !PortalTraceProgram.failed && job.a?.deepView == true && supported(job) &&
            gpuFor(level, eye, job) != null && PortalTraceProgram.ensure()

    private fun exitSide(job: Job, eye: Vec3): Int {
        val entrySide = if (job.planeA.signedDistance(eye) >= 0.0) 1.0 else -1.0
        return if (job.transform.vector(job.planeA.normal.scale(-entrySide)).dot(job.planeB.normal) >= 0.0) 1 else -1
    }

    fun draw(ctx: Ctx, view: View, job: Job): Boolean {
        val gpu = gpuFor(ctx.level, view.pos, job)
        if (gpu == null) {
            if (PortalRenderer.debugSkips && frame % 100 == 0) logger.info(
                "[portal] job to {} at depth {} not traced: {}", job.b.blockPos.toShortString(), view.depth, miss
            )
            return false
        }
        val region = gpu.regionOf(job.planeB.center)

        val face = PortalRenderer.projectFace(view, job, anySize = true) ?: return true
        val setup = rays(ctx, view, job, gpu, region) ?: return false
        if (!PortalTraceProgram.ensure()) return false

        view.target.bindWrite(true)

        PortalRenderer.applyScissor(view.scissor)

        RenderSystem.enableDepthTest()
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
        RenderSystem.depthMask(true)
        RenderSystem.colorMask(true, true, true, false)
        RenderSystem.disableBlend()
        RenderSystem.disableCull()

        GL11.glEnable(GL32.GL_DEPTH_CLAMP)

        try {
            PortalTraceProgram.draw(
                PortalRenderer.wallDepthPoly(face.polygon, view, job), PortalRenderer.PORTAL_NDC_DEPTH_BIAS, setup
            )
        } finally {
            GL11.glDisable(GL32.GL_DEPTH_CLAMP)
            RenderSystem.colorMask(true, true, true, true)
            RenderSystem.enableCull()
        }
        return true
    }

    fun ready(ctx: Ctx, view: View, job: Job): Boolean =
        wants(ctx, view, job) && gpuFor(ctx.level, view.pos, job) != null && PortalTraceProgram.ensure()

    private fun gpuFor(level: ClientLevel, eye: Vec3, job: Job): GpuScene? {
        val exit = Exit(job.b.blockPos.asLong(), exitSide(job, eye))
        val scene = sceneFor(level, exit, job.b)
        if (scene == null) {
            miss = "all $MAX_SCENES copied areas are in use"
            return null
        }

        scene.lastUsed = frame
        scene.rootUsed[exit] = frame
        val known = scene.roots.put(exit, job.b)
        if (known != null && known !== job.b) scene.dirty = true

        val gpu = scene.gpu
        if (gpu == null) {
            miss = if (scene.failed) "its area has too many blocks" else "its area is still being copied"
            return null
        }
        if (exit !in gpu.exits) {
            if (scene.build == null) scene.dirty = true
            miss = "it is not in the copied area yet"
            return null
        }
        if (gpu.regionOf(job.planeB.center) < 0) {
            miss = "its exit is outside the copied area"
            return null
        }
        gpu.updatePortals(frame)
        return gpu
    }

    fun captureObjects(ctx: Ctx) {
        val live = scenes.mapNotNull { s -> s.gpu?.takeIf { s.level === ctx.level && frame - s.lastUsed <= 2 } }
        if (live.isEmpty()) return
        if (!objects || objectsFailed) {
            for (gpu in live) gpu.setObjects(null)
            return
        }

        ctx.mc.profiler.push("portal_trace_objects")
        try {
            atlas.beginFrame()
            capture.beginFrame()
            capture.nether = ctx.level.effects().constantAmbientLight()

            val instances = ArrayList<ObjectInstance>()
            copyEntities(ctx, live, instances)
            copyBlockEntities(ctx, live, instances)

            val blocks = ctx.mc.textureManager.getTexture(InventoryMenu.BLOCK_ATLAS).id
            val textures = HashSet<Int>()
            for (i in instances) for (q in 0 until i.mesh.size) textures += i.mesh.textures[q]
            textures.remove(blocks)
            atlas.prepare(textures)
            for (gpu in live) {
                gpu.setObjects(TraceObjects.pack(gpu.regions, instances, maxObjectQuads) { if (it == blocks) null else atlas.slot(it) })
            }
        } catch (e: Exception) {
            logger.error("[portal] could not copy entities for the deep view, leaving them out", e)
            objectsFailed = true
            for (gpu in live) gpu.setObjects(null)
        } finally {
            ctx.mc.mainRenderTarget.bindWrite(true)
            ctx.mc.profiler.pop()
        }
    }

    private fun copyEntities(ctx: Ctx, live: List<GpuScene>, out: MutableList<ObjectInstance>) {
        val level = ctx.level
        val pairs = PortalRenderer.pairs(level).filter { !it.mirror && it.world == null && drawable(it) }
        capture.skipText = true

        for (entity in level.entitiesForRendering()) {
            if (out.size >= maxObjects) return
            val partial = ctx.deltaTracker.getGameTimeDeltaPartialTick(!level.tickRateManager().isEntityFrozen(entity))
            val now = entity.position()
            val between = if (entity.tickCount == 0) now else Vec3(
                Mth.lerp(partial.toDouble(), entity.xOld, entity.x),
                Mth.lerp(partial.toDouble(), entity.yOld, entity.y),
                Mth.lerp(partial.toDouble(), entity.zOld, entity.z),
            )
            val at = between.add(PortalEntityCrossing.arrivalOffset(entity, partial))
            val box = entity.boundingBox.move(at.subtract(now))
            val crossing = pairs.filter { PortalEntityCrossing.straddles(box, it.planeA) }
            if (crossing.isEmpty() && live.none { it.sees(box) }) continue

            val self = entity === ctx.camera.entity
            out += ObjectInstance(at.x, at.y, at.z, copyEntity(entity, partial, PoseStack()), self)

            for (p in crossing) {
                val there = p.transform.point(at)
                val pose = PoseStack()
                if (!p.transform.isTranslation) pose.mulPose(p.transform.rotationQuaternion())
                out += ObjectInstance(there.x, there.y, there.z, copyEntity(entity, partial, pose), self)
            }
        }
    }

    private fun copyEntity(entity: Entity, partial: Float, pose: PoseStack): ObjectMesh {
        val dispatcher = Minecraft.getInstance().entityRenderDispatcher
        capture.begin()
        dispatcher.render(
            entity, 0.0, 0.0, 0.0, Mth.rotLerp(partial, entity.yRotO, entity.yRot), partial, pose, capture,
            dispatcher.getPackedLightCoords(entity, partial)
        )
        return capture.finish()
    }

    private fun copyBlockEntities(ctx: Ctx, live: List<GpuScene>, out: MutableList<ObjectInstance>) {
        val dispatcher = ctx.mc.blockEntityRenderDispatcher
        val columns = HashSet<Pair<Int, Int>>()
        for (gpu in live) for (r in gpu.regions) {
            for (x in SectionPos.blockToSectionCoord(r.x)..SectionPos.blockToSectionCoord(r.x + r.sizeX - 1)) {
                for (z in SectionPos.blockToSectionCoord(r.z)..SectionPos.blockToSectionCoord(r.z + r.sizeZ - 1)) columns += x to z
            }
        }

        capture.skipText = false
        val kept = HashMap<BlockPos, CopiedBlockEntity>()
        for ([x, z] in columns) {
            val chunk = ctx.level.chunkSource.getChunk(x, z, false) ?: continue
            for (be in chunk.blockEntities.values) {
                if (out.size >= maxObjects) break
                val pos = be.blockPos
                if (live.none { it.reached(pos.x, pos.y, pos.z) } || dispatcher.getRenderer(be) == null) continue

                val old = blockEntities[pos]
                val due = Math.floorMod(frame + pos.hashCode(), max(1, blockEntityInterval)) == 0
                val copy = if (old != null && old.source === be && !due) old else {
                    capture.begin()
                    PortalRenderer.renderBlockEntity(dispatcher, be, ctx.level, ctx.partial, PoseStack(), capture)
                    CopiedBlockEntity(be, capture.finish())
                }
                kept[pos] = copy
                out += ObjectInstance(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble(), copy.mesh, false)
            }
        }
        blockEntities = kept
    }

    private fun sceneFor(level: ClientLevel, exit: Exit, portal: PortalControllerBlockEntity): Scene? {
        scenes.firstOrNull { it.level === level && it.gpu?.exits?.contains(exit) == true }?.let { return it }
        scenes.firstOrNull { it.level === level && exit in it.roots }?.let { return it }

        val center = portal.portalPlane.center
        scenes.firstOrNull { it.level === level && it.covers(center) }?.let { return it }

        if (scenes.size >= MAX_SCENES) {
            val oldest = scenes.minBy { it.lastUsed }
            if (frame - oldest.lastUsed <= 2) return null
            oldest.close()
            scenes.remove(oldest)
        }
        return Scene(level).also { scenes += it }
    }

    private fun rays(ctx: Ctx, view: View, job: Job, gpu: GpuScene, regionIndex: Int): PortalTraceProgram.Frame? {
        val pv = Matrix4d(view.projection).mul(Matrix4d(view.view))
        val inverse = Matrix3d(
            pv.m00(), pv.m01(), pv.m03(),
            pv.m10(), pv.m11(), pv.m13(),
            pv.m20(), pv.m21(), pv.m23(),
        )
        if (abs(inverse.determinant()) < 1e-12) return null
        inverse.invert()

        val offset = inverse.transform(Vector3d(-pv.m30(), -pv.m31(), -pv.m33()))
        val region = gpu.regions[regionIndex]
        val eye = job.transform.point(view.pos.add(offset.x, offset.y, offset.z))
            .subtract(region.x.toDouble(), region.y.toDouble(), region.z.toDouble())

        val dir = FloatArray(9)
        for (k in 0 until 3) {
            val c = inverse.getColumn(k, Vector3d())
            val v = job.transform.vector(Vec3(c.x, c.y, c.z))

            dir[k * 3] = v.x.toFloat()
            dir[k * 3 + 1] = v.y.toFloat()
            dir[k * 3 + 2] = v.z.toFloat()
        }

        val n = job.planeB.normal
        val center = job.planeB.center.subtract(region.x.toDouble(), region.y.toDouble(), region.z.toDouble())
        val corners = job.planeB.corners
        val fog = if (job.a?.noFog == true || view.via?.a?.noFog == true) null else if (PortalRenderer.irisMode) irisFog(ctx) else view.fog?.takeUnless { it.recursive } ?: PortalRenderer.frameFog
        val color = fogColor(fog)

        val light = ctx.gameRenderer.lightTexture()
        val previousLight = RenderSystem.getShaderTexture(2)
        light.turnOnLightLayer()
        val lightmap = RenderSystem.getShaderTexture(2)
        RenderSystem.setShaderTexture(2, previousLight)

        val blocks = ctx.mc.textureManager.getTexture(InventoryMenu.BLOCK_ATLAS)
        blocks.setFilter(false, true)

        return PortalTraceProgram.Frame(
            gpu.cellTexture, gpu.quadTexture, gpu.portalTexture, blocks.id, lightmap,
            dir, Vector3f(eye.x.toFloat(), eye.y.toFloat(), eye.z.toFloat()),
            floatArrayOf(n.x.toFloat(), n.y.toFloat(), n.z.toFloat(), center.dot(n).toFloat()),
            corners[0].subtract(region.x.toDouble(), region.y.toDouble(), region.z.toDouble()),
            corners[1].subtract(corners[0]), corners[3].subtract(corners[0]),
            regionIndex, gpu.portalIndex(job.b.blockPos.asLong(), regionIndex),
            max(1, maxHops), maxSteps, gpu.regionCells, gpu.regionPortals,
            gpu.objectTexture, gpu.objectQuadTexture, atlas.texture, gpu.regionObjects, hidesSelf(view, job),
            hidesNearSelf(ctx, view, job), color, skyColor(ctx, color),
            fog?.start ?: FAR_FOG, max(fog?.end ?: (FAR_FOG * 2f), (fog?.start ?: FAR_FOG) + 0.1f),
        )
    }

    private fun irisFog(ctx: Ctx): Fog {
        val distance = ctx.mc.options.effectiveRenderDistance * 16f
        return Fog(distance * IrisCompat.planeFogStart, distance * IrisCompat.planeFogEnd, 0, RenderSystem.getShaderFogColor().copyOf())
    }

    private fun hidesSelf(view: View, job: Job): Boolean {
        return job.a?.noSelfRender == true || view.via?.a?.noSelfRender == true
    }

    private fun hidesNearSelf(ctx: Ctx, view: View, job: Job): Boolean {
        if (job.mirror || ctx.camera.isDetached) return false
        val eye = ctx.camera.entity.getEyePosition(ctx.partial)
        val radius = PortalRenderer.SELF_HIDE_RADIUS * PortalRenderer.SELF_HIDE_RADIUS
        val touching = abs(job.planeA.signedDistance(eye)) < 1.0 && eye.distanceToSqr(view.pos) < radius
        return touching || eye.distanceToSqr(job.transform.point(view.pos)) < radius
    }

    private fun fogColor(fog: Fog?): FloatArray {
        val c = fog?.color ?: RenderSystem.getShaderFogColor()
        return floatArrayOf(c[0], c[1], c[2], if (fog == null) 0f else 1f)
    }

    private fun skyColor(ctx: Ctx, fog: FloatArray): FloatArray {
        if (ctx.level.effects().skyType() != DimensionSpecialEffects.SkyType.NORMAL) return floatArrayOf(fog[0], fog[1], fog[2])
        val sky = ctx.level.getSkyColor(ctx.camera.position, ctx.partial)
        return floatArrayOf(sky.x.toFloat(), sky.y.toFloat(), sky.z.toFloat())
    }

    private fun discover(
        pairs: List<PairInfo>, roots: Collection<PortalControllerBlockEntity>, reach: Double,
    ): List<PairInfo> {
        val left = pairs.filterTo(ArrayList()) { drawable(it) }
        val found = ArrayList<PairInfo>()
        val open = ArrayDeque<AABB>()
        for (root in roots) if (!root.isRemoved) open += root.portalPlane.quadBox

        while (open.isNotEmpty() && found.size < maxPortals) {
            val box = open.removeFirst().inflate(reach)
            val near = left.filter { box.intersects(it.planeA.quadBox) }.sortedBy { it.order }
            for (p in near) {
                if (found.size >= maxPortals) break
                left.remove(p)
                found += p
                if (p.world == null && fits(p.planeB)) open += p.planeB.quadBox
            }
        }
        return found
    }

    private fun links(pairs: List<PairInfo>): Set<Pair<Long, Long>> =
        pairs.mapTo(HashSet()) { it.a.blockPos.asLong() to if (it.world == null) it.b.blockPos.asLong() else Long.MIN_VALUE }

    private fun regionsFor(boxes: List<AABB>, wantedMargin: Int): List<TraceRegion> {
        val limit = (maxRegionSize - 2 * MIN_MARGIN).toDouble()
        val groups = ArrayList<AABB>()
        for (box in boxes) {
            var best = -1
            var bestGrowth = Double.MAX_VALUE
            for ([i, group] in groups.withIndex()) {
                val both = group.minmax(box)
                if (max(both.xsize, max(both.ysize, both.zsize)) > limit) continue
                val growth = both.xsize + both.ysize + both.zsize - group.xsize - group.ysize - group.zsize
                if (growth < bestGrowth) { best = i; bestGrowth = growth }
            }
            if (best >= 0) groups[best] = groups[best].minmax(box)
            else if (groups.size < PortalTraceProgram.MAX_REGIONS) groups += box
        }

        return groups.map { g ->
            fun span(from: Double, to: Double): Pair<Int, Int> {
                val margin = min(wantedMargin.toDouble(), (maxRegionSize - (to - from)) * 0.5 - 1.0)
                val start = floor(from - margin).toInt()
                return start to min(maxRegionSize, ceil(to + margin).toInt() - start)
            }
            val [x, sx] = span(g.minX, g.maxX)
            val [y, sy] = span(g.minY, g.maxY)
            val [z, sz] = span(g.minZ, g.maxZ)
            TraceRegion(x, y, z, sx, sy, sz)
        }
    }

    private fun regionAt(regions: List<TraceRegion>, p: Vec3): Int {
        var best = -1
        var bestDepth = 0.0
        for ([i, r] in regions.withIndex()) {
            val depth = r.depthOf(p.x, p.y, p.z)
            if (depth > bestDepth) { best = i; bestDepth = depth }
        }
        return best
    }

    private class Build(private val level: ClientLevel, roots: Map<Exit, PortalControllerBlockEntity>, shrink: Int) {
        private val pairs = discover(PortalRenderer.pairs(level), roots.values, REACHES[shrink])
        private val links = links(pairs)
        val regions: List<TraceRegion>
        private val mesh: TraceMesh
        private val queues: Array<IntStack>
        private val exits = HashSet<Exit>()
        private val waiting = ArrayList<Pair<PairInfo, Int>>()
        private val uncapped = ArrayDeque<Pair<PortalControllerBlockEntity, Int>>()
        private val capture = QuadCapture().also {
            it.flat = !level.effects().constantAmbientLight() && level.getShade(Direction.DOWN, true) == 1f
        }
        private val pose = PoseStack()
        private val random = RandomSource.create()
        private val pos = BlockPos.MutableBlockPos()
        private var tooBig = false
        private var packing: CompletableFuture<TraceMesh.Packed>? = null

        init {
            val boxes = ArrayList<AABB>()
            for (root in roots.values) if (!root.isRemoved) boxes += root.portalPlane.quadBox

            for (p in pairs) {
                boxes += p.planeA.quadBox
                if (p.world == null && fits(p.planeB)) boxes += p.planeB.quadBox
            }

            regions = regionsFor(boxes, if (shrink == 0) regionMargin else min(regionMargin, MARGINS[shrink]))
            mesh = TraceMesh(regions)
            queues = Array(regions.size) { IntStack() }

            for (p in pairs) {
                val open = p.openSide
                if (open >= 0) waiting += p to 1
                if (open <= 0) waiting += p to -1
            }
            for ([exit, portal] in roots) if (!portal.isRemoved) leave(exit, portal)
        }

        private fun leave(exit: Exit, portal: PortalControllerBlockEntity) {
            if (!exits.add(exit)) return
            val plane = portal.portalPlane
            uncapped += portal to exit.side
            samples(plane, exit.side) { region, index ->
                val r = regions[region]
                if (r.state[index] == TraceRegion.UNSEEN) {
                    r.state[index] = TraceRegion.QUEUED
                    queues[region].push(index)
                }
            }
        }

        private inline fun samples(plane: PortalPlane, side: Int, use: (region: Int, index: Int) -> Unit) {
            val c = plane.corners
            val u = c[1].subtract(c[0])
            val v = c[3].subtract(c[0])
            val nu = ceil(u.length()).toInt().coerceIn(1, 64)
            val nv = ceil(v.length()).toInt().coerceIn(1, 64)
            for (i in 0 until nu) for (j in 0 until nv) for (depth in SAMPLE_DEPTHS) {
                val p = c[0].add(u.scale((i + 0.5) / nu)).add(v.scale((j + 0.5) / nv)).add(plane.normal.scale(side * depth))
                for ([region, r] in regions.withIndex()) {
                    val x = floor(p.x).toInt() - r.x
                    val y = floor(p.y).toInt() - r.y
                    val z = floor(p.z).toInt() - r.z
                    if (r.contains(x, y, z)) use(region, r.index(x, y, z))
                }
            }
        }

        private fun followPortals(): Boolean {
            var any = false
            val it = waiting.iterator()

            while (it.hasNext()) {
                val [p, side] = it.next()
                var seen = false

                samples(p.planeA, side) { region, index ->
                    if (regions[region].state[index] == TraceRegion.OPEN) seen = true
                }

                if (!seen) continue

                it.remove()

                if (p.world != null || !fits(p.planeB)) continue

                val out = p.transform.vector(p.planeA.normal.scale(-side.toDouble())).dot(p.planeB.normal)
                leave(Exit(p.b.blockPos.asLong(), if (out >= 0.0) 1 else -1), p.b)
                any = true
            }

            return any
        }

        fun advance(deadline: Long): Boolean {
            packing?.let { return it.isDone }

            while (!tooBig) {
                while (uncapped.isNotEmpty()) {
                    val [portal, side] = uncapped.removeFirst()
                    copyCaps(portal, side)
                }
                val region = queues.indexOfFirst { it.size > 0 }
                if (region < 0) {
                    if (followPortals()) continue
                    break
                }
                val queue = queues[region]
                var n = 0
                while (queue.size > 0) {
                    visit(region, queue.pop())
                    if (++n and 31 == 0 && System.nanoTime() > deadline) return false
                }
                if (mesh.size > maxQuads) tooBig = true
            }

            if (tooBig) {
                logger.info("[portal] deep view: over {} block faces around {} portals", maxQuads, pairs.size)
                return true
            }
            packing = CompletableFuture.supplyAsync({ mesh.pack() }, Util.backgroundExecutor())
            return false
        }

        private fun visit(region: Int, index: Int) {
            val r = regions[region]
            val lx = index % r.sizeX
            val lz = index / r.sizeX % r.sizeZ
            val ly = index / (r.sizeX * r.sizeZ)
            pos.set(r.x + lx, r.y + ly, r.z + lz)

            val state = level.getBlockState(pos)
            val solid = !state.isAir && state.isSolidRender(level, pos)
            r.state[index] = if (solid) TraceRegion.SOLID else TraceRegion.OPEN
            if (!state.isAir && mesh.size <= maxQuads) copyBlock(region, lx, ly, lz, state)
            if (solid) return

            for (d in DIRECTIONS) {
                val x = lx + d.stepX
                val y = ly + d.stepY
                val z = lz + d.stepZ
                if (!r.contains(x, y, z)) continue
                val next = r.index(x, y, z)
                if (r.state[next] != TraceRegion.UNSEEN) continue
                r.state[next] = TraceRegion.QUEUED
                queues[region].push(next)
            }
        }

        private fun copyCaps(portal: PortalControllerBlockEntity, side: Int) {
            val plane = portal.portalPlane
            val region = regionAt(regions, plane.center)
            if (region < 0) return
            val r = regions[region]
            val from = plane.center.subtract(plane.normal.scale(side * CAP_DISTANCE))

            val caps = PoseStack()
            caps.translate(from.x - r.x, from.y - r.y, from.z - r.z)

            PortalRenderer.emitClipCaps(portal, plane, from, object : PortalRenderer.CapOutput {
                override fun buffer(pos: BlockPos, state: BlockState): VertexConsumer {
                    capture.end()
                    val x = pos.x - r.x
                    val y = pos.y - r.y
                    val z = pos.z - r.z
                    capture.begin(mesh.takeIf { r.contains(x, y, z) }, region, x, y, z, kindOf(state), 0f, 0f, 0f)
                    return capture
                }

                override fun finish() = capture.end()
            }, caps)
            capture.end()
        }

        private fun copyBlock(region: Int, lx: Int, ly: Int, lz: Int, state: BlockState) {
            val blocks = Minecraft.getInstance().blockRenderer
            val fluid = state.fluidState
            if (!fluid.isEmpty) {

                capture.begin(mesh, region, lx, ly, lz, kindOf(ItemBlockRenderTypes.getRenderLayer(fluid)),
                    (lx - (pos.x and 15)).toFloat(), (ly - (pos.y and 15)).toFloat(), (lz - (pos.z and 15)).toFloat())

                blocks.renderLiquid(pos, level, capture, state, fluid)

                capture.end()
            }
            if (state.renderShape != RenderShape.MODEL) return

            capture.begin(mesh, region, lx, ly, lz, kindOf(state),
                lx.toFloat(), ly.toFloat(), lz.toFloat())
            pose.pushPose()
            blocks.renderBatched(state, pos, level, pose, capture, true, random)
            pose.popPose()
            capture.end()
        }

        private val kinds = IdentityHashMap<BlockState, Int>()

        private fun kindOf(state: BlockState): Int = kinds.getOrPut(state) {
            val types = ModelLayers.of(state, random) ?: return@getOrPut kindOf(ItemBlockRenderTypes.getChunkRenderType(state))
            // Transparency comes from the texture, so the most see-through layer fits all faces of a block.
            types.maxOfOrNull { kindOf(it) } ?: TraceMesh.SOLID
        }

        private fun kindOf(type: RenderType): Int = when (type) {
            RenderType.translucent(), RenderType.tripwire() -> TraceMesh.TRANSLUCENT
            RenderType.cutout() -> TraceMesh.CUTOUT
            RenderType.cutoutMipped() -> TraceMesh.CUTOUT_MIPPED
            RenderType.solid() -> TraceMesh.SOLID
            else -> TraceMesh.CUTOUT
        }

        fun finish(): GpuScene? {
            val packed = packing?.join() ?: return null
            val limit = GL11.glGetInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE)

            if (packed.cells.size > limit || packed.quadCount * TraceMesh.TEXELS > limit) {
                logger.warn("[portal] deep view skipped: the GPU's texture buffers are limited to {} entries", limit)
                return null
            }

            return GpuScene(level, regions, packed, exits, links)
        }
    }

    private object ModelLayers {
        private val method: Method? = BakedModel::class.java.methods.firstOrNull {
            it.name == "getRenderTypes" && it.parameterCount == 3 && it.parameterTypes[0] == BlockState::class.java
        }
        private val noData: Any? = method?.let { m ->
            runCatching { m.parameterTypes[2].getField("EMPTY").get(null) }.getOrNull()
        }

        fun of(state: BlockState, random: RandomSource): List<RenderType>? {
            val method = method ?: return null
            if (noData == null) return null
            return runCatching {
                val model = Minecraft.getInstance().blockRenderer.getBlockModel(state)
                (method.invoke(model, state, random, noData) as Iterable<*>).filterIsInstance<RenderType>()
            }.getOrNull()
        }
    }

    private class IntStack {
        private var data = IntArray(1024)
        var size = 0
            private set

        fun push(v: Int) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = v
        }

        fun pop() = data[--size]
    }

    private class QuadCapture : VertexConsumer {
        private val quad = FloatArray(TraceMesh.STRIDE * 4)
        private var vertex = -1

        var flat = false
        private var mesh: TraceMesh? = null
        private var region = 0
        private var cx = 0
        private var cy = 0
        private var cz = 0
        private var kind = 0
        private var ox = 0f
        private var oy = 0f
        private var oz = 0f

        fun begin(mesh: TraceMesh?, region: Int, cx: Int, cy: Int, cz: Int, kind: Int, ox: Float, oy: Float, oz: Float) {
            this.mesh = mesh
            this.region = region
            this.cx = cx
            this.cy = cy
            this.cz = cz
            this.kind = kind
            this.ox = ox
            this.oy = oy
            this.oz = oz
            vertex = -1
        }

        fun end() {
            if (vertex == 3) flush()
            vertex = -1
            mesh = null
        }

        private fun flush() {
            if (flat) addShade()
            mesh?.add(region, cx, cy, cz, quad, kind)
            vertex = -1
        }

        private fun addShade() {
            val s = TraceMesh.STRIDE
            val ax = quad[s] - quad[0]
            val ay = quad[s + 1] - quad[1]
            val az = quad[s + 2] - quad[2]
            val bx = quad[2 * s] - quad[0]
            val by = quad[2 * s + 1] - quad[1]
            val bz = quad[2 * s + 2] - quad[2]
            val nx = ay * bz - az * by
            val ny = az * bx - ax * bz
            val nz = ax * by - ay * bx
            val size = abs(nx) + abs(ny) + abs(nz)
            val shade = when {
                size <= 0f -> return
                abs(ny) > size * 0.99f -> if (ny > 0f) return else 0.5f
                abs(nz) > size * 0.99f -> 0.8f
                abs(nx) > size * 0.99f -> 0.6f
                else -> return
            }
            for (i in 0 until 4) {
                val color = quad[i * s + 5].toInt()
                quad[i * s + 5] = rgb(color shr 16 and 255, color shr 8 and 255, color and 255, shade)
            }
        }

        private fun rgb(r: Int, g: Int, b: Int, scale: Float): Float =
            (((r * scale).toInt() shl 16) or ((g * scale).toInt() shl 8) or (b * scale).toInt()).toFloat()

        override fun addVertex(x: Float, y: Float, z: Float): VertexConsumer {
            if (vertex == 3) flush()
            vertex++
            val o = vertex * TraceMesh.STRIDE
            quad[o] = x + ox
            quad[o + 1] = y + oy
            quad[o + 2] = z + oz
            quad[o + 5] = 0xFFFFFF.toFloat()
            quad[o + 6] = 0f
            return this
        }

        override fun setColor(red: Int, green: Int, blue: Int, alpha: Int): VertexConsumer {
            // Shader packs can move ambient occlusion to the alpha. It is 255 otherwise.
            quad[vertex * TraceMesh.STRIDE + 5] = rgb(red and 255, green and 255, blue and 255, (alpha and 255) / 255f)
            return this
        }

        override fun setUv(u: Float, v: Float): VertexConsumer {
            quad[vertex * TraceMesh.STRIDE + 3] = u
            quad[vertex * TraceMesh.STRIDE + 4] = v
            return this
        }

        override fun setUv1(u: Int, v: Int): VertexConsumer = this

        override fun setUv2(u: Int, v: Int): VertexConsumer {
            quad[vertex * TraceMesh.STRIDE + 6] = ((u and 255) + (v and 255) * 256).toFloat()
            return this
        }

        override fun setNormal(normalX: Float, normalY: Float, normalZ: Float): VertexConsumer = this
    }

    private class GpuScene(
        private val level: ClientLevel, val regions: List<TraceRegion>, packed: TraceMesh.Packed,
        val exits: Set<Exit>, val links: Set<Pair<Long, Long>>,
    ) {
        private val buffers = IntArray(5) { GL15.glGenBuffers() }
        private val textures = IntArray(5) { GL11.glGenTextures() }
        val cellTexture get() = textures[0]
        val quadTexture get() = textures[1]
        val portalTexture get() = textures[2]
        val objectTexture get() = textures[3]
        val objectQuadTexture get() = textures[4]
        val regionObjects = IntArray(PortalTraceProgram.MAX_REGIONS * 4)

        val regionCells = IntArray(PortalTraceProgram.MAX_REGIONS * 4)
        val regionPortals = IntArray(PortalTraceProgram.MAX_REGIONS * 2)
        private val sources = links.mapTo(HashSet()) { it.first }
        private val slots = HashMap<Pair<Long, Int>, Int>()
        private var updated = -1

        init {
            for ([i, r] in regions.withIndex()) {
                regionCells[i * 4] = packed.bases[i]
                regionCells[i * 4 + 1] = r.sizeX
                regionCells[i * 4 + 2] = r.sizeY
                regionCells[i * 4 + 3] = r.sizeZ
            }
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffers[0])
            GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, packed.cells, GL15.GL_STATIC_DRAW)
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffers[1])
            GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, if (packed.quadCount > 0) packed.quads else FloatArray(4), GL15.GL_STATIC_DRAW)
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffers[2])
            GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, FloatArray(4), GL15.GL_STREAM_DRAW)

            upload(3, FloatArray(4))
            upload(4, FloatArray(4))

            for (i in 0 until 5) {
                GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, textures[i])
                GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, if (i == 0) GL30.GL_R32UI else GL30.GL_RGBA32F, buffers[i])
            }
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0)
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0)
        }

        fun close() {
            for (t in textures) GL11.glDeleteTextures(t)
            for (b in buffers) GL15.glDeleteBuffers(b)
        }

        private fun upload(buffer: Int, data: FloatArray) {
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffers[buffer])
            GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, data, GL15.GL_STREAM_DRAW)
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0)
        }

        fun setObjects(objects: TraceObjects?) {
            regionObjects.fill(0)
            if (objects == null) return
            objects.ranges.copyInto(regionObjects)
            upload(3, objects.data)
            upload(4, objects.quads)
        }

        fun reached(x: Int, y: Int, z: Int): Boolean = regions.any { r ->
            r.contains(x - r.x, y - r.y, z - r.z) && r.state[r.index(x - r.x, y - r.y, z - r.z)] != TraceRegion.UNSEEN
        }

        fun sees(box: AABB): Boolean {
            val x = Mth.floor((box.minX + box.maxX) * 0.5)
            val z = Mth.floor((box.minZ + box.maxZ) * 0.5)
            return reached(x, Mth.floor(box.minY + 0.1), z) || reached(x, Mth.floor((box.minY + box.maxY) * 0.5), z) ||
                reached(x, Mth.floor(box.maxY - 0.1), z)
        }

        fun regionOf(p: Vec3) = regionAt(regions, p)

        fun portalIndex(portal: Long, region: Int): Int = slots[portal to region] ?: -1

        // Portals are read again every frame, so moving and turning ones stay correct without a new copy.
        fun updatePortals(frame: Int) {
            if (updated == frame) return
            updated = frame

            class Slot(val pair: PairInfo, val region: Int)

            val list = ArrayList<Slot>()
            slots.clear()
            val pairs = PortalRenderer.pairs(level).filter { it.a.blockPos.asLong() in sources && drawable(it) }

            for ([i, r] in regions.withIndex()) {
                regionPortals[i * 2] = list.size

                for (p in pairs) {
                    val c = p.planeA.center
                    if (r.depthOf(c.x, c.y, c.z) <= 0.0) continue
                    slots[p.a.blockPos.asLong() to i] = list.size
                    list += Slot(p, i)
                }

                regionPortals[i * 2 + 1] = list.size - regionPortals[i * 2]
            }

            val data = FloatArray(max(1, list.size) * PortalTraceProgram.PORTAL_TEXELS * 4)
            var o = 0
            for (slot in list) {
                val p = slot.pair
                val from = regions[slot.region]
                val plane = p.planeA
                val corners = plane.corners
                val e1 = corners[1].subtract(corners[0])
                val e2 = corners[3].subtract(corners[0])
                val turned = if (e1.cross(e2).dot(plane.normal) >= 0.0) 1 else -1

                val out = if (p.world == null) regionAt(regions, p.planeB.center) else -1
                val to = regions[max(out, 0)]
                val t = p.transform
                val shift = t.point(Vec3(from.x.toDouble(), from.y.toDouble(), from.z.toDouble()))
                    .subtract(to.x.toDouble(), to.y.toDouble(), to.z.toDouble())
                val x = t.vector(Vec3(1.0, 0.0, 0.0))
                val y = t.vector(Vec3(0.0, 1.0, 0.0))
                val z = t.vector(Vec3(0.0, 0.0, 1.0))
                val next = if (out < 0) -1 else portalIndex(p.b.blockPos.asLong(), out)

                fun row(a: Double, b: Double, c: Double, d: Double) {
                    data[o++] = a.toFloat(); data[o++] = b.toFloat(); data[o++] = c.toFloat(); data[o++] = d.toFloat()
                }
                row(corners[0].x - from.x, corners[0].y - from.y, corners[0].z - from.z, out.toDouble())
                row(e1.x, e1.y, e1.z, (p.openSide * turned).toDouble())
                row(e2.x, e2.y, e2.z, next.toDouble())
                row(x.x, y.x, z.x, shift.x)
                row(x.y, y.y, z.y, shift.y)
                row(x.z, y.z, z.z, shift.z)
            }
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffers[2])
            GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, data, GL15.GL_STREAM_DRAW)
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0)
        }
    }

    private val SAMPLE_DEPTHS = doubleArrayOf(0.25, 0.75)
    private val DIRECTIONS = Direction.entries.toTypedArray()
}