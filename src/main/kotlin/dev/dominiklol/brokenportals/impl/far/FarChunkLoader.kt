package dev.dominiklol.brokenportals.impl.far

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos

internal object FarChunkLoader {
    private const val LOADED_ONLY = 0
    private const val BUSY_DIVISOR = 4

    fun request(player: ServerPlayer, level: ServerLevel, chunks: Long2IntOpenHashMap, refresh: Boolean) {
        if (chunks.isEmpty()) return
        val source = level.chunkSource
        var free = if (FarChunks.busy(player)) FarChunks.maxLoading / BUSY_DIVISOR else FarChunks.maxLoading

        for (key in inOrder(chunks)) {
            val loaded = source.getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key)) != null

            if (loaded) {
                if (!refresh) continue
            } else {
                if (free <= 0) continue
                free--
            }

            val pos = ChunkPos(key)
            source.addRegionTicket(FarChunkSender.TICKET, pos, LOADED_ONLY, pos)
        }
    }

    fun want(chunks: Long2IntOpenHashMap, key: Long, priority: Int) {
        if (!chunks.containsKey(key) || priority < chunks.get(key)) chunks.put(key, priority)
    }

    fun inOrder(chunks: Long2IntOpenHashMap): List<Long> = chunks.keys.toLongArray().sortedBy { chunks.get(it) }
}
