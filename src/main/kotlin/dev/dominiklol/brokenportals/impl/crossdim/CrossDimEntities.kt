package dev.dominiklol.brokenportals.impl.crossdim

import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import it.unimi.dsi.fastutil.longs.LongSet
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import dev.dominiklol.brokenportals.impl.mixin.features.portal.ChunkMapEntitiesAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.TrackedEntityCrossAccessor

class CrossDimEntities(val level: ServerLevel, player: ServerPlayer) {
    val connection = CrossDimConnection(player, level.dimension())
    private var seen = IntOpenHashSet()

    private fun tracked(id: Int): TrackedEntityCrossAccessor? {
        val map = (level.chunkSource.chunkMap as ChunkMapEntitiesAccessor).`bp$getEntityMap`()
        val t = map.get(id) ?: return null
        return t as TrackedEntityCrossAccessor
    }

    fun update(chunks: LongSet) {
        val player = connection.player
        val now = IntOpenHashSet()

        if (!chunks.isEmpty()) {
            var minX = Int.MAX_VALUE; var minZ = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE; var maxZ = Int.MIN_VALUE
            val it = chunks.iterator()
            while (it.hasNext()) {
                val p = it.nextLong()
                val x = ChunkPos.getX(p); val z = ChunkPos.getZ(p)
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            }
            val box = AABB(
                minX * 16.0, level.minBuildHeight.toDouble(), minZ * 16.0,
                maxX * 16.0 + 16.0, level.maxBuildHeight.toDouble(), maxZ * 16.0 + 16.0
            )
            for (e in level.getEntities(null as Entity?, box) { !it.isRemoved }) {
                if (!chunks.contains(ChunkPos.asLong(e.blockX shr 4, e.blockZ shr 4))) continue
                val t = tracked(e.id) ?: continue
                now.add(e.id)
                if (seen.contains(e.id)) continue
                t.`bp$getSeenBy`().add(connection)
                pair(t, player)
            }
        }

        val gone = IntOpenHashSet()
        val it = seen.iterator()
        while (it.hasNext()) {
            val id = it.nextInt()
            if (now.contains(id)) continue
            val t = tracked(id)
            if (t != null && t.`bp$getSeenBy`().remove(connection)) {
                CrossDimCapture.run(player, connection::send) { t.`bp$getServerEntity`().removePairing(player) }
            } else {
                gone.add(id)
            }
        }
        if (!gone.isEmpty()) connection.send(ClientboundRemoveEntitiesPacket(*gone.toIntArray()))
        seen = now
    }

    private fun pair(t: TrackedEntityCrossAccessor, player: ServerPlayer) {
        CrossDimCapture.run(player, connection::send) { t.`bp$getServerEntity`().addPairing(player) }
    }

    fun release() {
        val it = seen.iterator()
        while (it.hasNext()) tracked(it.nextInt())?.`bp$getSeenBy`()?.remove(connection)
        seen.clear()
    }
}
