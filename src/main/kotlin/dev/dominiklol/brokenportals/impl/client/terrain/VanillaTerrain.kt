package dev.dominiklol.brokenportals.impl.client.terrain

import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.client.far.FarSections
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.ViewAreaAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.LevelRendererAccessor
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import it.unimi.dsi.fastutil.objects.ObjectArrayList
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.ViewArea
import net.minecraft.client.renderer.chunk.RenderRegionCache
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import java.util.*
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

object VanillaTerrain : PortalTerrain {
    private const val MAX_COMPILES_PER_FRAME = 32
    private const val RETRY_FRAMES = 200

    private var frame = 0
    private var compileBudget = 0
    private val lastRequested = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MIN_VALUE / 2) }

    private var lastWarm = 0
    private var saved: ObjectArrayList<SectionRenderDispatcher.RenderSection>? = null

    private var current: ObjectArrayList<SectionRenderDispatcher.RenderSection>? = null

    private var statCandidates = 0
    private var statChunkMissing = 0
    private var statUncompiled = 0
    private var statScheduled = 0

    private class CachedPass(
        val renderer: LevelRenderer,
        val pos: Vec3,
        val view: Matrix4f,
        val warm: ObjectArrayList<SectionRenderDispatcher.RenderSection>,
        val frame: Int,
        val center: Long,
        val recursive: PortalTerrain.RecursivePass?,
    )

    private fun viewCenter(): Long =
        Minecraft.getInstance().player?.let { SectionPos.of(it).asLong() } ?: 0L

    private val cachedPasses = HashMap<Long, CachedPass>()
    private var passKey: Long? = null
    private var passView: Matrix4f? = null
    private var recursivePass: PortalTerrain.RecursivePass? = null
    private var statReused = 0

    override fun beginFrame() {
        frame++
        statReused = 0
        compileBudget = MAX_COMPILES_PER_FRAME

        TranslucentOrder.cleanUp(frame)

        if (lastRequested.size > 50_000) lastRequested.clear()
        if (cachedPasses.size > 128) cachedPasses.entries.removeIf { frame - it.value.frame >= PortalTerrain.REUSE_FRAMES }
    }

    override fun setPass(key: Long?, view: Matrix4f?, recursive: PortalTerrain.RecursivePass?) {
        passKey = key
        passView = view
        recursivePass = recursive
    }

    override fun prepare(lr: LevelRenderer, level: ClientLevel, vPos: Vec3, warmFrustum: Frustum, twistBounds: AABB?): Any {
        val key = passKey
        val view = passView
        val recursive = recursivePass
        if (twistBounds == null && key != null && view != null) {
            val c = cachedPasses[key]
            if (c != null && c.renderer === lr && frame - c.frame < PortalTerrain.REUSE_FRAMES && c.center == viewCenter() &&
                c.recursive == recursive &&
                c.pos.distanceToSqr(vPos) < 1e-10 && c.view.equals(view, 1e-6f)
            ) {
                statReused++
                lastWarm = c.warm.size

                scheduleCompiles(lr, level, c.warm, recursive?.focus(vPos) ?: vPos)
                return c.warm
            }
        }

        val focus = recursive?.focus(vPos) ?: vPos
        val cull = if (recursive == null) LevelRenderer.offsetFrustum(warmFrustum) else warmFrustum
        val warm = collect(lr, level, focus, cull, twistBounds)
        lastWarm = warm.size
        scheduleCompiles(lr, level, warm, focus)
        if (twistBounds == null && key != null && view != null) {
            cachedPasses[key] = CachedPass(lr, vPos, Matrix4f(view), warm, frame, viewCenter(), recursive)
        }
        return warm
    }

    override fun beginFace(
        lr: LevelRenderer, level: ClientLevel, vPos: Vec3, faceFrustum: Frustum, prepared: Any?, exit: PortalPlane?, twistBounds: AABB?
    ): Boolean {
        @Suppress("UNCHECKED_CAST")
        val warm = prepared as? List<SectionRenderDispatcher.RenderSection> ?: return false
        val acc = lr as LevelRendererAccessor
        val face = ObjectArrayList<SectionRenderDispatcher.RenderSection>()
        val camSide = exit?.signedDistance(vPos) ?: 0.0
        for (s in warm) {
            val bounds = box(s.origin)
            if (exit != null && camSide != 0.0 && behindExit(bounds, exit, camSide)) continue
            if (faceFrustum.isVisible(bounds) || twistBounds?.intersects(bounds) == true) face.add(s)
        }

        face.sortWith(compareBy { distSqr(it.origin, vPos) })
        current = face

        saved = acc.`bp$VisibleSections`()
        acc.`bp$SetVisibleSections`(face)
        return true
    }

    override fun endFace(lr: LevelRenderer) {
        saved?.let { (lr as LevelRendererAccessor).`bp$SetVisibleSections`(it) }
        saved = null
        current = null
    }

    override fun drawTranslucent(eye: Vec3, draw: () -> Unit) {
        val sections = current
        val key = passKey
        if (sections == null || key == null) draw() else TranslucentOrder.draw(sections, key, eye, frame, draw)
    }

    override fun isSectionReady(lr: LevelRenderer, pos: BlockPos): Boolean {
        FarSections.existing(
            SectionPos.blockToSectionCoord(pos.x), SectionPos.blockToSectionCoord(pos.y), SectionPos.blockToSectionCoord(pos.z)
        )?.let { return it.compiled.get() !== SectionRenderDispatcher.CompiledSection.UNCOMPILED }
        return lr.isSectionCompiled(pos)
    }

    override fun onFarChunkLoaded(level: ClientLevel, x: Int, z: Int) = FarSections.onChunkLoaded(level, x, z)

    override fun onFarChunkUnloaded(level: ClientLevel, x: Int, z: Int, replaced: Boolean) =
        FarSections.onChunkUnloaded(level, x, z)

    private val lastCenter = WeakHashMap<ViewArea, Long>()

    override fun driveSecondary(lr: LevelRenderer, level: ClientLevel, vPos: Vec3) {
        val dispatcher = lr.sectionRenderDispatcher ?: return
        dispatcher.setCamera(vPos)
        (lr as LevelRendererAccessor).`bp$ViewArea`()?.let { area ->
            val key = ChunkPos.asLong(SectionPos.posToSectionCoord(vPos.x), SectionPos.posToSectionCoord(vPos.z))
            if (lastCenter[area] != key) {
                area.repositionCamera(vPos.x, vPos.z)
                lastCenter[area] = key
            }
        }
        dispatcher.uploadAllPendingUploads()
    }

    override fun stats() =
        "vanilla candidates=$statCandidates chunkMissing=$statChunkMissing warm=$lastWarm uncompiled=$statUncompiled scheduled=$statScheduled reused=$statReused"

    private val mainVisible = LongOpenHashSet()

    private var mainRenderer: LevelRenderer? = null

    private fun mainBuilds(lr: LevelRenderer, s: SectionRenderDispatcher.RenderSection): Boolean {
        if (lr !== mainRenderer) return false
        val o = s.origin
        return mainVisible.contains(SectionPos.asLong(o.x shr 4, o.y shr 4, o.z shr 4))
    }

    override fun captureMainView(lr: LevelRenderer) {
        mainRenderer = lr
        mainVisible.clear()
        for (s in (lr as LevelRendererAccessor).`bp$VisibleSections`()) {
            val o = s.origin
            mainVisible.add(SectionPos.asLong(o.x shr 4, o.y shr 4, o.z shr 4))
        }
    }

    override fun mainViewSees(lr: LevelRenderer, level: ClientLevel, box: AABB): Boolean? {
        val y0 = max(SectionPos.blockToSectionCoord(box.minY), level.minSection)
        val y1 = min(SectionPos.blockToSectionCoord(box.maxY), level.maxSection - 1)
        if (y0 > y1) return null
        for (x in SectionPos.blockToSectionCoord(box.minX)..SectionPos.blockToSectionCoord(box.maxX))
            for (z in SectionPos.blockToSectionCoord(box.minZ)..SectionPos.blockToSectionCoord(box.maxZ))
                for (y in y0..y1) if (mainVisible.contains(SectionPos.asLong(x, y, z))) return true
        return false
    }

    private val cursor = BlockPos.MutableBlockPos()

    private fun collect(lr: LevelRenderer, level: ClientLevel, vPos: Vec3, frustum: Frustum, twistBounds: AABB? = null): ObjectArrayList<SectionRenderDispatcher.RenderSection> {
        val out = ObjectArrayList<SectionRenderDispatcher.RenderSection>()
        val area = (lr as LevelRendererAccessor).`bp$ViewArea`() as? ViewAreaAccessor ?: return out
        val radius = PortalTerrain.reach.toDouble()
        val radiusSq = radius * radius
        val r = ceil(radius / 16.0).toInt()
        val cx = SectionPos.blockToSectionCoord(vPos.x)
        val cy = SectionPos.blockToSectionCoord(vPos.y)
        val cz = SectionPos.blockToSectionCoord(vPos.z)
        val minY = max(level.minSection, cy - r)
        val maxY = min(level.maxSection - 1, cy + r)

        statCandidates = 0; statChunkMissing = 0; statUncompiled = 0

        val colMinY = (minY shl 4).toDouble()
        val colMaxY = ((maxY + 1) shl 4).toDouble()

        for (sx in cx - r..cx + r) for (sz in cz - r..cz + r) {
            val x0 = (sx shl 4).toDouble()
            val z0 = (sz shl 4).toDouble()
            val dx = max(0.0, max(x0 - vPos.x, vPos.x - (x0 + 16.0)))
            val dz = max(0.0, max(z0 - vPos.z, vPos.z - (z0 + 16.0)))
            if (dx * dx + dz * dz > radiusSq) continue
            val column = AABB(x0, colMinY, z0, x0 + 16.0, colMaxY, z0 + 16.0)
            if (!frustum.isVisible(column) && twistBounds?.intersects(column) != true) continue

            if (!level.chunkSource.hasChunk(sx, sz)) { statChunkMissing++; continue }
            for (sy in minY..maxY) {
                cursor.set(sx shl 4, sy shl 4, sz shl 4)
                val section = area.`bp$getRenderSectionAt`(cursor)?.takeIf { it.origin == cursor }
                    ?: FarSections.get(sx, sy, sz)
                    ?: continue
                if (distSqr(section.origin, vPos) > radiusSq) continue
                statCandidates++
                val bounds = box(section.origin)
                if (!frustum.isVisible(bounds) && twistBounds?.intersects(bounds) != true) continue
                if (section.compiled.get() === SectionRenderDispatcher.CompiledSection.UNCOMPILED) statUncompiled++
                out.add(section)
            }
        }
        return out
    }

    private fun scheduleCompiles(lr: LevelRenderer, level: ClientLevel, sections: List<SectionRenderDispatcher.RenderSection>, vPos: Vec3) {
        statScheduled = 0
        if (compileBudget <= 0) return
        val dispatcher = lr.sectionRenderDispatcher ?: return
        val light = level.lightEngine

        val wanted = sections.filter { s ->
            val far = isFar(s)
            val needs = if (far) {
                s.isDirty ||
                    (s.compiled.get() === SectionRenderDispatcher.CompiledSection.UNCOMPILED &&
                        frame - lastRequested.get(s.origin.asLong()) >= RETRY_FRAMES)
            } else {
                s.isDirty && (!s.isDirtyFromPlayer || !mainBuilds(lr, s))
            }
            needs && light.lightOnInSection(SectionPos.of(s.origin)) && neighboursLoaded(level, s.origin)
        }
        if (wanted.isEmpty()) return

        val cache = RenderRegionCache()
        for (s in wanted.sortedBy { distSqr(it.origin, vPos) }) {
            if (compileBudget <= 0) break
            s.rebuildSectionAsync(dispatcher, cache)
            s.setNotDirty()
            lastRequested.put(s.origin.asLong(), frame)
            compileBudget--
            statScheduled++
        }
    }

    private fun isFar(s: SectionRenderDispatcher.RenderSection): Boolean {
        val o = s.origin
        return FarSections.existing(
            SectionPos.blockToSectionCoord(o.x), SectionPos.blockToSectionCoord(o.y), SectionPos.blockToSectionCoord(o.z)
        ) === s
    }

    private fun neighboursLoaded(level: ClientLevel, origin: BlockPos): Boolean {
        val cx = SectionPos.blockToSectionCoord(origin.x)
        val cz = SectionPos.blockToSectionCoord(origin.z)
        for (dx in -1..1) for (dz in -1..1) if (!level.chunkSource.hasChunk(cx + dx, cz + dz)) return false
        return true
    }

    private fun behindExit(bounds: AABB, exit: PortalPlane, camSide: Double): Boolean {
        if (exit.oriented) return exit.entirelyOnSide(bounds, camSide, 1e-4)
        val plane = exit.center.get(exit.axis)
        return if (camSide > 0.0) bounds.min(exit.axis) >= plane else bounds.max(exit.axis) <= plane
    }

    private fun box(o: BlockPos) = AABB(o.x.toDouble(), o.y.toDouble(), o.z.toDouble(), o.x + 16.0, o.y + 16.0, o.z + 16.0)

    private fun distSqr(o: BlockPos, p: Vec3): Double {
        val dx = o.x + 8.0 - p.x
        val dy = o.y + 8.0 - p.y
        val dz = o.z + 8.0 - p.z
        return dx * dx + dy * dy + dz * dz
    }

    fun fillMissing(lr: LevelRenderer, level: ClientLevel, camPos: Vec3, frustum: Frustum) {
        val visible = (lr as LevelRendererAccessor).`bp$VisibleSections`()
        val present = ReferenceOpenHashSet(visible)
        for (s in collect(lr, level, camPos, LevelRenderer.offsetFrustum(frustum))) {
            if (present.add(s)) visible.add(s)
        }
    }
}
