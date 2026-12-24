package dev.dominiklol.brokenportals.api.client

import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.SectionPos
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import java.util.*
import java.util.concurrent.ConcurrentHashMap

object ClientPortalRegistry {
    private val controllers: MutableSet<PortalControllerBlockEntity> =
        Collections.newSetFromMap(ConcurrentHashMap())

    @Volatile
    private var version = 0

    private const val REFRESH_TICKS = 10L

    private const val MAX_INDEXED_SIZE = 256.0

    private class LevelCache(
        val version: Int,
        val builtAt: Long,
        val list: List<PortalControllerBlockEntity>,
        val byChunk: Long2ObjectOpenHashMap<MutableList<PortalControllerBlockEntity>>,
        val always: List<PortalControllerBlockEntity>,
    )

    private val caches: MutableMap<Level, LevelCache> = Collections.synchronizedMap(WeakHashMap())

    fun add(be: PortalControllerBlockEntity) {
        controllers.add(be)
        version++
    }

    fun remove(be: PortalControllerBlockEntity) {
        controllers.remove(be)
        version++
    }

    @JvmStatic
    fun invalidate() {
        version++
    }

    fun snapshot(level: Level): List<PortalControllerBlockEntity> = cache(level).list

    fun near(level: Level, pos: Vec3, radius: Double): List<PortalControllerBlockEntity> {
        val c = cache(level)
        if (c.list.isEmpty()) return emptyList()
        val r2 = radius * radius
        var out: ArrayList<PortalControllerBlockEntity>? = null

        fun consider(be: PortalControllerBlockEntity) {
            if (be.isRemoved || be.worldAabb.distanceToSqr(pos) > r2) return
            val o = out ?: ArrayList<PortalControllerBlockEntity>(4).also { out = it }
            for (q in o) if (q === be) return
            o += be
        }

        for (be in c.always) consider(be)
        val x0 = SectionPos.posToSectionCoord(pos.x - radius)
        val x1 = SectionPos.posToSectionCoord(pos.x + radius)
        val z0 = SectionPos.posToSectionCoord(pos.z - radius)
        val z1 = SectionPos.posToSectionCoord(pos.z + radius)
        for (x in x0..x1) for (z in z0..z1) {
            val list = c.byChunk.get(ChunkPos.asLong(x, z)) ?: continue
            for (be in list) consider(be)
        }
        return out ?: emptyList()
    }

    fun forget(level: Level) {
        controllers.removeIf { it.level === level }
        caches.remove(level)
        version++
    }

    fun clear() {
        controllers.clear()
        caches.clear()
        version++
    }

    private fun cache(level: Level): LevelCache {
        val now = level.gameTime
        val v = version
        caches[level]?.let { if (it.version == v && now - it.builtAt < REFRESH_TICKS && now >= it.builtAt) return it }

        val list = ArrayList<PortalControllerBlockEntity>()
        val byChunk = Long2ObjectOpenHashMap<MutableList<PortalControllerBlockEntity>>()
        val always = ArrayList<PortalControllerBlockEntity>()

        for (be in controllers) {
            if (be.isRemoved || be.level !== level) continue
            if (be.linkMode != PortalLinkMode.MASTER && !be.mirror && be.linked == null && be.linkedPos == null) continue
            list += be

            val box = be.worldAabb
            if (be.animating || maxOf(box.xsize, box.ysize, box.zsize) > MAX_INDEXED_SIZE) {
                always += be
                continue
            }
            val x0 = SectionPos.posToSectionCoord(box.minX)
            val x1 = SectionPos.posToSectionCoord(box.maxX)
            val z0 = SectionPos.posToSectionCoord(box.minZ)
            val z1 = SectionPos.posToSectionCoord(box.maxZ)
            for (x in x0..x1) for (z in z0..z1) {
                byChunk.computeIfAbsent(ChunkPos.asLong(x, z)) { ArrayList(2) }.add(be)
            }
        }

        return LevelCache(v, now, list, byChunk, always).also { caches[level] = it }
    }
}