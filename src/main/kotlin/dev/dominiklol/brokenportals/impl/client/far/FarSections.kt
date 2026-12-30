package dev.dominiklol.brokenportals.impl.client.far

import dev.dominiklol.brokenportals.impl.client.renderer.PortalOcclusionQueries
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.client.renderer.trace.PortalTracer
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher
import net.minecraft.core.SectionPos
import net.minecraft.world.level.ChunkPos
import java.util.*

object FarSections {
    private class Store(val level: ClientLevel) {
        val sections = Long2ObjectOpenHashMap<SectionRenderDispatcher.RenderSection>()
        val columns = LongOpenHashSet()

        fun dropColumn(x: Int, z: Int) {
            if (!columns.remove(ChunkPos.asLong(x, z))) return
            for (sy in level.minSection until level.maxSection) {
                sections.remove(SectionPos.asLong(x, sy, z))?.releaseBuffers()
            }
        }

        fun markColumnDirty(x: Int, z: Int) {
            if (!columns.contains(ChunkPos.asLong(x, z))) return
            for (sy in level.minSection until level.maxSection) sections[SectionPos.asLong(x, sy, z)]?.isDirty = false
        }
    }

    private val stores = WeakHashMap<ClientLevel, Store>()

    private fun store(level: ClientLevel): Store = stores.getOrPut(level) { Store(level) }

    @JvmStatic
    fun onChunkData(level: ClientLevel, x: Int, z: Int) {
        PortalOcclusionQueries.invalidate(level)
        PortalRenderer.chunkChanged(level, x, z)
        PortalTracer.columnChanged(level, x, z)
        stores[level]?.markColumnDirty(x, z)
    }

    @JvmStatic
    fun onChunkDropped(level: ClientLevel, x: Int, z: Int) {
        PortalOcclusionQueries.invalidate(level)
        PortalRenderer.chunkChanged(level, x, z)
        PortalTracer.columnChanged(level, x, z)
        stores[level]?.dropColumn(x, z)
    }

    fun onChunkLoaded(level: ClientLevel, x: Int, z: Int) {
        val s = store(level)
        s.columns.add(ChunkPos.asLong(x, z))
        s.markColumnDirty(x, z)
    }

    fun onChunkUnloaded(level: ClientLevel, x: Int, z: Int) {
        stores[level]?.dropColumn(x, z)
    }

    fun get(sx: Int, sy: Int, sz: Int): SectionRenderDispatcher.RenderSection? {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return null
        if (!level.chunkSource.hasChunk(sx, sz)) return null
        val s = store(level)
        val key = SectionPos.asLong(sx, sy, sz)
        s.sections[key]?.let { return it }
        val dispatcher = mc.levelRenderer.sectionRenderDispatcher ?: return null
        val section = dispatcher.RenderSection(0, sx shl 4, sy shl 4, sz shl 4)
        section.isDirty = false
        s.sections[key] = section
        s.columns.add(ChunkPos.asLong(sx, sz))
        return section
    }

    fun existing(sx: Int, sy: Int, sz: Int): SectionRenderDispatcher.RenderSection? {
        val level = Minecraft.getInstance().level ?: return null
        return stores[level]?.sections?.get(SectionPos.asLong(sx, sy, sz))
    }

    @JvmStatic
    fun markDirty(level: ClientLevel, sx: Int, sy: Int, sz: Int, important: Boolean) {
        PortalOcclusionQueries.invalidate(level)
        PortalTracer.sectionChanged(level, sx, sy, sz)
        stores[level]?.sections?.get(SectionPos.asLong(sx, sy, sz))?.isDirty = important
    }

    @JvmStatic
    fun markAllDirty(level: ClientLevel) {
        PortalOcclusionQueries.invalidate(level)
        PortalTracer.allChanged(level)
        stores[level]?.sections?.values?.forEach { it.isDirty = false }
    }

    fun forget(level: ClientLevel) {
        PortalTracer.forget(level)
        val s = stores.remove(level) ?: return
        for (section in s.sections.values) section.releaseBuffers()
    }
}