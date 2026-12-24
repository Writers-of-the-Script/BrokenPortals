package dev.dominiklol.brokenportals.impl.crossdim

import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ChunkHolder
import net.minecraft.server.level.FullChunkStatus
import net.minecraft.server.level.ServerLevel
import net.thebrokenscript.brokencore.api.platform.PlatformUtil

@ForceRuntimeInit
object UntickedChunkBroadcast {
    private val pending = ReferenceOpenHashSet<ChunkHolder>()

    init {
        PlatformUtil.onServerTickEnd { flush() }
    }

    @JvmStatic
    fun blockSet(level: ServerLevel, pos: BlockPos) {
        val chunk = level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) ?: return
        if (chunk.fullStatus.isOrAfter(FullChunkStatus.BLOCK_TICKING)) return
        level.chunkSource.blockChanged(pos)
    }

    @JvmStatic
    fun mark(holder: ChunkHolder) {
        pending.add(holder)
    }

    private fun flush() {
        if (pending.isEmpty()) return

        val holders = pending.toTypedArray()

        pending.clear()

        for (holder in holders) {
            if (holder.tickingChunk != null) continue

            val chunk = holder.fullChunkFuture.getNow(ChunkHolder.UNLOADED_LEVEL_CHUNK).orElse(null) ?: continue

            holder.broadcastChanges(chunk)
        }
    }
}
