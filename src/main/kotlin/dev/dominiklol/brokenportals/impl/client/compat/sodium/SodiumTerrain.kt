@file:Suppress("unused")

package dev.dominiklol.brokenportals.impl.client.compat.sodium

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.client.terrain.PortalTerrain
import dev.dominiklol.brokenportals.impl.mixin.compat.sodium.RenderSectionManagerAccessor
import dev.dominiklol.brokenportals.impl.mixin.compat.sodium.SodiumWorldRendererAccessor
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet
import net.caffeinemc.mods.sodium.client.SodiumClientMod
import net.caffeinemc.mods.sodium.client.gl.device.RenderDevice
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager
import net.caffeinemc.mods.sodium.client.render.chunk.lists.OcclusionSectionCollector
import net.caffeinemc.mods.sodium.client.render.chunk.lists.SectionCollector
import net.caffeinemc.mods.sodium.client.render.chunk.lists.SortedRenderLists
import net.caffeinemc.mods.sodium.client.render.chunk.lists.TreeSectionCollector
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import net.caffeinemc.mods.sodium.client.render.viewport.ViewportProvider
import net.caffeinemc.mods.sodium.client.world.LevelRendererExtension
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3d
import kotlin.math.max
import kotlin.math.min

object SodiumTerrain : PortalTerrain {
    private const val FLAG_BLOCK_DATA = 1
    private const val FLAG_LIGHT_DATA = 2
    private const val FLAG_ALL = 3

    private val LOGGER = LogUtils.getLogger()

    @JvmField
    var occlusionCulling = true

    private var saved: SortedRenderLists? = null
    private var savedManager: RenderSectionManager? = null
    private var installed: SortedRenderLists? = null
    private var replacedWarned = false
    private var statPending = 0
    private var statLists = 0

    private val preparedTrees = ReferenceOpenHashSet<Any>()

    private class CachedPass(
        val manager: RenderSectionManager,
        val pos: Vec3,
        val view: Matrix4f,
        val lists: SortedRenderLists,
        val regions: Set<RenderRegion>,
        val frame: Int,
        val sections: Int,
        val recursive: PortalTerrain.RecursivePass?,
        val exit: PortalPlane?,
    )

    private val cachedPasses = HashMap<Long, CachedPass>()
    private var frameCounter = 0
    private var passKey: Long? = null
    private var passView: Matrix4f? = null
    private var recursivePass: PortalTerrain.RecursivePass? = null

    @JvmField
    var statReused = 0

    private fun worldRenderer(lr: LevelRenderer): SodiumWorldRenderer? =
        (lr as LevelRendererExtension).`sodium$getWorldRenderer`()

    private fun manager(lr: LevelRenderer): RenderSectionManager? {
        val renderer = worldRenderer(lr) ?: return null
        return (renderer as SodiumWorldRendererAccessor).`bp$getRenderSectionManager`()
    }

    override fun beginFrame() {
        preparedTrees.clear()
        frameCounter++
        statReused = 0
        if (cachedPasses.size > 128) {
            cachedPasses.entries.removeIf { frameCounter - it.value.frame >= PortalTerrain.REUSE_FRAMES }
        }
    }

    override fun setPass(key: Long?, view: Matrix4f?, recursive: PortalTerrain.RecursivePass?) {
        passKey = key
        passView = view
        recursivePass = recursive
    }

    override fun prepare(lr: LevelRenderer, level: ClientLevel, vPos: Vec3, warmFrustum: Frustum, twistBounds: AABB?): Any? = null

    override fun beginFace(
        lr: LevelRenderer, level: ClientLevel, vPos: Vec3, faceFrustum: Frustum, prepared: Any?, exit: PortalPlane?, twistBounds: AABB?
    ): Boolean {
        val rsm = manager(lr) ?: return false
        val acc = rsm as RenderSectionManagerAccessor

        val key = passKey
        val view = passView
        val recursive = recursivePass
        if (twistBounds != null && key != null) cachedPasses.remove(key)
        if (twistBounds == null && key != null && view != null) {
            val c = cachedPasses[key]
            if (c != null && c.manager === rsm && frameCounter - c.frame < PortalTerrain.REUSE_FRAMES &&
                c.sections == acc.`bp$getSectionByPosition`().size &&
                c.recursive == recursive && c.exit == exit &&
                c.pos.distanceToSqr(vPos) < 1e-10 && c.view.equals(view, 1e-6f)
            ) {
                statReused++
                SodiumPortalLists.useTouched(c.regions)
                install(rsm, acc, c.lists)
                return true
            }
        }

        val viewport = (faceFrustum as ViewportProvider).`sodium$createViewport`()
        val rebuildQueue = SodiumClientMod.options().performance.chunkBuildDeferMode.importantRebuildQueueType
        val sortQueue = acc.`bp$getSortBehavior`().deferMode.importantRebuildQueueType

        val baseDistance = min(acc.`bp$getRenderDistance`() * 16f, PortalTerrain.reach)

        val distance = baseDistance + (recursive?.focus(vPos)?.distanceTo(vPos)?.toFloat() ?: 0f)

        SodiumPortalLists.usePool(key)
        val frame = SodiumPortalLists.begin()
        val collector: SectionCollector = try {
            val culled = if (recursive == null && twistBounds == null && exit != null && !exit.oriented && occlusionCulling) {
                val c = OcclusionSectionCollector(frame, rebuildQueue, sortQueue).portal()
                if (PortalOcclusionCuller.findVisible(c, acc.`bp$getSectionByPosition`(), level, viewport, exit, distance)) c else null
            } else null

            culled ?: run {
                val c = TreeSectionCollector(frame, rebuildQueue, sortQueue, acc.`bp$getSectionByPosition`()).portal()
                val tree = acc.`bp$getRenderableSectionTree`()
                if (preparedTrees.add(tree)) tree.prepareForTraversal()
                tree.traverse(c, viewport, distance)
                c
            }

        } finally {
            SodiumPortalLists.end()
            SodiumPortalLists.usePool(null)
        }

        statPending = SodiumPortalTasks.of(rsm).add(collector.taskLists)

        val lists = collector.createRenderLists(viewport)
        statLists = collector.unsortedRenderLists.size

        if (twistBounds == null && key != null && view != null) {
            cachedPasses[key] = CachedPass(
                rsm, vPos, Matrix4f(view), lists, SodiumPortalLists.touchedRegions(), frameCounter,
                acc.`bp$getSectionByPosition`().size, recursive, exit
            )
        }
        install(rsm, acc, lists)
        return true
    }

    private fun install(rsm: RenderSectionManager, acc: RenderSectionManagerAccessor, lists: SortedRenderLists) {
        SodiumPortalLists.clearTouchedBatches()
        val owner = savedManager
        if (owner != null && owner !== rsm) restore()
        if (saved == null) {
            saved = rsm.renderLists
            savedManager = rsm
        }
        acc.`bp$setRenderLists`(lists)
        installed = lists
    }

    override fun endFace(lr: LevelRenderer) {
        restore()
        SodiumPortalLists.clearTouchedBatches()
    }

    override fun interrupted() = SodiumPortalLists.clearTouchedBatches()

    private fun restore() {
        val previous = saved ?: return
        val owner = savedManager
        val ours = installed
        saved = null
        savedManager = null
        installed = null
        if (owner == null) return

        if (owner.renderLists !== ours && !replacedWarned) {
            replacedWarned = true
            LOGGER.warn("[portal] Sodium replaced the render lists during a portal pass; restoring the main ones")
        }
        (owner as RenderSectionManagerAccessor).`bp$setRenderLists`(previous)
    }

    private fun <T : SectionCollector> T.portal(): T = also { (it as PortalCollectorFlag).`bp$setPortal`(true) }

    override fun isSectionReady(lr: LevelRenderer, pos: BlockPos): Boolean =
        worldRenderer(lr)?.isSectionReady(
            SectionPos.blockToSectionCoord(pos.x), SectionPos.blockToSectionCoord(pos.y), SectionPos.blockToSectionCoord(pos.z)
        ) ?: false

    override fun onFarChunkLoaded(level: ClientLevel, x: Int, z: Int) {
        ChunkTrackerHolder.get(level).onChunkStatusAdded(x, z, FLAG_BLOCK_DATA)
        level.queueLightUpdate {
            if (level.chunkSource.hasChunk(x, z)) ChunkTrackerHolder.get(level).onChunkStatusAdded(x, z, FLAG_LIGHT_DATA)
        }
    }

    override fun onFarChunkUnloaded(level: ClientLevel, x: Int, z: Int, replaced: Boolean) {
        if (replaced) return
        ChunkTrackerHolder.get(level).onChunkStatusRemoved(x, z, FLAG_ALL)
    }

    override fun driveSecondary(lr: LevelRenderer, level: ClientLevel, vPos: Vec3) {
        val swr = worldRenderer(lr) ?: return
        RenderDevice.enterManagedCode()
        try {
            var rsm = (swr as SodiumWorldRendererAccessor).`bp$getRenderSectionManager`() ?: return
            if ((rsm as RenderSectionManagerAccessor).`bp$getRenderDistance`() != Minecraft.getInstance().options.effectiveRenderDistance) {
                swr.reload()
                rsm = (swr as SodiumWorldRendererAccessor).`bp$getRenderSectionManager`() ?: return
            }
            val m = rsm
            val acc = m as RenderSectionManagerAccessor

            m.beforeSectionUpdates()
            ChunkTrackerHolder.get(level).forEachEvent({ x, z -> m.onChunkAdded(x, z) }, { x, z -> m.onChunkRemoved(x, z) })
            m.prepareFrame(Vector3d(vPos.x, vPos.y, vPos.z))
            m.cleanupAndFlip()
            m.updateChunks(false)

            val frame = SodiumPortalLists.begin()
            try {
                val rebuildQueue = SodiumClientMod.options().performance.chunkBuildDeferMode.importantRebuildQueueType
                val sortQueue = acc.`bp$getSortBehavior`().deferMode.importantRebuildQueueType
                acc.`bp$setSectionCollector`(null)
                acc.`bp$setLastSectionCollector`(
                    TreeSectionCollector(frame, rebuildQueue, sortQueue, acc.`bp$getSectionByPosition`()).portal()
                )
                m.uploadChunks()
            } finally {
                SodiumPortalLists.end()
                acc.`bp$setSectionCollector`(null)
                acc.`bp$setLastSectionCollector`(null)
                SodiumPortalLists.clearTouchedBatches()
            }
        } finally {
            RenderDevice.exitManagedCode()
        }
    }

    override fun stats() = "sodium regions=$statLists pendingQueued=$statPending reused=$statReused"

    override fun mainViewSees(lr: LevelRenderer, level: ClientLevel, box: AABB): Boolean? {
        val minY = max(box.minY, level.minBuildHeight.toDouble())
        val maxY = min(box.maxY, level.maxBuildHeight.toDouble())
        if (minY >= maxY) return null
        val wr = worldRenderer(lr) ?: return null
        return wr.isBoxVisible(box.minX, minY, box.minZ, box.maxX, maxY, box.maxZ)
    }
}
