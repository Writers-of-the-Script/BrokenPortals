package dev.dominiklol.brokenportals.impl.client.compat.sodium

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion
import java.util.*

object SodiumPortalLists {
    private const val MAX_POOLS = 128

    private val shared = WeakHashMap<RenderRegion, ChunkRenderList>()
    private val pools = HashMap<Long, WeakHashMap<RenderRegion, ChunkRenderList>>()
    private var pool = shared

    private var touched = ReferenceOpenHashSet<RenderRegion>()

    private var frame = -1

    @JvmStatic
    fun listFor(region: RenderRegion): ChunkRenderList {
        touched.add(region)
        return pool.getOrPut(region) { ChunkRenderList(region) }
    }

    fun usePool(key: Long?) {
        if (key == null) {
            pool = shared
            return
        }
        if (pools.size > MAX_POOLS && key !in pools) pools.clear()
        pool = pools.getOrPut(key) { WeakHashMap() }
    }

    fun begin(): Int {
        touched = ReferenceOpenHashSet()
        if (frame < -1_000_000_000) frame = -1
        return frame--
    }

    fun end() {}

    fun touchedRegions(): Set<RenderRegion> = touched

    fun useTouched(regions: Set<RenderRegion>) {
        touched = regions as? ReferenceOpenHashSet<RenderRegion> ?: ReferenceOpenHashSet(regions)
    }

    fun clearTouchedBatches() {
        for (region in touched) region.clearAllCachedBatches()
    }
}