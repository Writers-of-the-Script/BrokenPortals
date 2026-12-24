package dev.dominiklol.brokenportals.impl.client.far

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.LevelChunk
import dev.dominiklol.brokenportals.impl.client.terrain.PortalTerrain
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.ClientLevelEntityStorageAccessor
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Consumer

class FarChunkStore {
    private val chunks = ConcurrentHashMap<Long, LevelChunk>()

    fun get(x: Int, z: Int): LevelChunk? = chunks[ChunkPos.asLong(x, z)]

    val size: Int get() = chunks.size

    fun load(
        level: ClientLevel, x: Int, z: Int, buf: FriendlyByteBuf, tag: CompoundTag,
        consumer: Consumer<ClientboundLevelChunkPacketData.BlockEntityTagOutput>
    ): LevelChunk {
        val pos = ChunkPos(x, z)
        val chunk = LevelChunk(level, pos)
        chunk.replaceWithPacketData(buf, tag, consumer)
        chunks[pos.toLong()] = chunk
        (level as ClientLevelEntityStorageAccessor).`bp$getEntityStorage`().startTicking(pos)
        PortalTerrain.active.onFarChunkLoaded(level, x, z)
        return chunk
    }

    fun discard(level: ClientLevel, x: Int, z: Int) {
        val chunk = chunks.remove(ChunkPos.asLong(x, z)) ?: return
        chunk.clearAllBlockEntities()
        PortalTerrain.active.onFarChunkUnloaded(level, x, z, replaced = true)
    }

    fun unload(level: ClientLevel, x: Int, z: Int) {
        val chunk = chunks.remove(ChunkPos.asLong(x, z)) ?: return
        level.unload(chunk)
        PortalTerrain.active.onFarChunkUnloaded(level, x, z, replaced = false)
    }

    fun adopt(level: ClientLevel, chunk: LevelChunk): Boolean {
        val pos = chunk.pos
        if (chunks.putIfAbsent(pos.toLong(), chunk) != null) return false
        PortalTerrain.active.onFarChunkLoaded(level, pos.x, pos.z)
        return true
    }
}
