package dev.dominiklol.brokenportals.impl.crossdim

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import it.unimi.dsi.fastutil.longs.LongSet
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket
import dev.dominiklol.brokenportals.impl.compat.sable.SablePortalMount
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.biome.BiomeManager
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.far.*
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets
import dev.dominiklol.brokenportals.impl.far.PortalChunkRange
import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.impl.viewing.PortalViewingServer
import java.util.*
import kotlin.math.max

object CrossDimSender {
    @JvmField
    var unloadsPerPass = 32

    private class DimState(val level: ServerLevel, player: ServerPlayer) {
        val sent = LongOpenHashSet()
        var queue: List<Long> = emptyList()
        var next = 0
        val entities = CrossDimEntities(level, player)
    }

    private class State(val player: ServerPlayer, val home: ServerLevel) {
        val dims = HashMap<ResourceKey<Level>, DimState>()

        fun release() {
            for (ds in dims.values) ds.entities.release()
        }
    }

    private val states = HashMap<UUID, State>()

    fun forget(uuid: UUID) {
        states.remove(uuid)?.release()
    }

    fun switchHome(player: ServerPlayer, newHome: ServerLevel, oldHome: ServerLevel, oldHeld: LongSet): LongSet {
        val prev = states[player.uuid]
        val st = State(player, newHome)
        var destHeld: LongSet = LongOpenHashSet()
        if (prev != null && prev.player === player) {
            for ([dim, ds] in prev.dims) {
                if (dim == newHome.dimension()) {
                    destHeld = ds.sent
                    ds.entities.release()
                } else {
                    st.dims[dim] = ds
                }
            }
        }
        st.dims[oldHome.dimension()] = DimState(oldHome, player).also { it.sent.addAll(oldHeld) }
        states[player.uuid] = st
        return destHeld
    }

    @JvmStatic
    fun crossViewersAt(level: ServerLevel, x: Double, z: Double): List<ServerPlayer> =
        crossViewers(level, ChunkPos(Mth.floor(x) shr 4, Mth.floor(z) shr 4))

    @JvmStatic
    fun crossViewers(level: ServerLevel, pos: ChunkPos): List<ServerPlayer> {
        if (states.isEmpty()) return emptyList()
        val dim = level.dimension()
        val key = pos.toLong()
        var out: MutableList<ServerPlayer>? = null
        for (st in states.values) {
            val ds = st.dims[dim] ?: continue
            if (ds.level === level && ds.sent.contains(key) && st.player.level() !== level) {
                if (out == null) out = ArrayList(2)
                out += st.player
            }
        }
        return out ?: emptyList()
    }

    fun sentIn(player: ServerPlayer, level: ServerLevel): LongSet {
        val st = states[player.uuid] ?: return LongOpenHashSet()
        val ds = st.dims[level.dimension()]
        return if (st.player === player && ds != null && ds.level === level) ds.sent else LongOpenHashSet()
    }

    @JvmStatic
    fun openViews(player: ServerPlayer): Map<ServerLevel, LongSet> {
        val st = states[player.uuid] ?: return emptyMap()
        if (st.player !== player) return emptyMap()
        return st.dims.values.associate { it.level to it.sent }
    }

    fun update(
        server: MinecraftServer, player: ServerPlayer, full: Set<PortalControllerBlockEntity>, refreshTickets: Boolean,
        nested: Map<ServerLevel, NestedPortalChunks.Want>,
    ) {
        if (!FarChunks.active) return
        val home = player.serverLevel()
        var st = states[player.uuid]
        if (st == null || st.player !== player || st.home !== home) {
            st?.release()
            st = State(player, home)
            states[player.uuid] = st
        }

        val wanted = wanted(server, player, home, full, refreshTickets, nested)

        var unloads = unloadsPerPass
        val lingering = HashSet<ResourceKey<Level>>()

        val dimIt = st.dims.entries.iterator()
        while (dimIt.hasNext()) {
            val [dim, ds] = dimIt.next()
            val want = wanted[dim]
            ds.queue = emptyList()
            ds.next = 0
            val it = ds.sent.iterator()
            while (it.hasNext()) {
                val p = it.nextLong()
                if (want == null || !want.chunks.containsKey(p)) {
                    val chunk = ChunkPos(p)

                    if (!SablePortalMount.isPlot(ds.level, chunk)) {
                        if (unloads <= 0) {
                            lingering.add(dim)
                            continue
                        }

                        unloads--

                        CrossDimPackets.sendWrapped(player, dim, ClientboundForgetLevelChunkPacket(chunk))
                    }

                    it.remove()
                }

            }
            if (want == null && dim !in lingering) {
                ds.entities.release()
                CrossDimPackets.sendClose(player, DimClosePayload(dim))
                dimIt.remove()
            }
        }

        for ([dim, want] in wanted) {
            var ds = st.dims[dim]

            if (ds == null) {
                ds = DimState(want.level, player)
                st.dims[dim] = ds
                CrossDimPackets.sendOpen(player, openPayload(want.level, want.center))
            }

            val held = ds.sent
            ds.queue = want.chunks.entries
                .filter { !held.contains(it.key) && !SablePortalMount.isPlot(want.level, ChunkPos(it.key)) }
                .sortedBy { it.value }
                .map { it.key }
            ds.next = 0
        }

        for ([dim, ds] in st.dims) {
            if (dim !in lingering) {
                ds.entities.update(ds.sent)
                continue
            }

            val want = wanted[dim]
            val visible = LongOpenHashSet()

            if (want != null) {
                val it = ds.sent.iterator()

                while (it.hasNext()) {
                    val p = it.nextLong()
                    if (want.chunks.containsKey(p)) visible.add(p)
                }
            }

            ds.entities.update(visible)
        }
    }

    fun sendQueued(player: ServerPlayer, budget: ChunkBudget) {
        val st = states[player.uuid] ?: return
        if (st.player !== player || st.home !== player.serverLevel()) return

        for ([dim, ds] in st.dims) {
            while (ds.next < ds.queue.size) {
                if (budget.spent) return
                val p = ds.queue[ds.next++]
                if (ds.sent.contains(p)) continue
                val chunk = ds.level.chunkSource.getChunkNow(ChunkPos.getX(p), ChunkPos.getZ(p)) ?: continue

                CrossDimPackets.sendWrapped(
                    player, dim, ClientboundLevelChunkWithLightPacket(chunk, ds.level.lightEngine, null, null)
                )
                ds.sent.add(p)
                budget.use()
            }
        }
    }

    private fun openPayload(level: ServerLevel, center: ChunkPos): DimOpenPayload {
        val typeKey = level.dimensionTypeRegistration().unwrapKey()
            .orElseThrow { IllegalStateException("Dimension type of ${level.dimension().location()} isn't registered") }
        return DimOpenPayload(
            level.dimension(), typeKey, BiomeManager.obfuscateSeed(level.seed), level.isFlat, level.isDebug,
            center.x, center.z
        )
    }

    private class Wanted(val level: ServerLevel, val center: ChunkPos) {
        val chunks = HashMap<Long, Int>()
        val far = Long2IntOpenHashMap()
    }

    private fun wanted(
        server: MinecraftServer, player: ServerPlayer, home: ServerLevel,
        full: Set<PortalControllerBlockEntity>, refreshTickets: Boolean, nested: Map<ServerLevel, NestedPortalChunks.Want>,
    ): Map<ResourceKey<Level>, Wanted> {
        val out = HashMap<ResourceKey<Level>, Wanted>()
        val viewDist = server.playerList.viewDistance
        val reach = (viewDist + 1) * 16.0
        val fullRadius = FarChunks.fullRadius(player)
        val span = max(fullRadius, viewDist)
        val eye = player.eyePosition

        for (be in ServerPortalRegistry.of(home)) {
            if (be.isRemoved || be.noRender) continue
            if (be.worldAabb.distanceToSqr(eye) > reach * reach) continue
            if (!PortalViewingServer.isViewing(player, be)) continue

            val r = if (be in full) fullRadius else FarChunks.nearRadius
            val range = PortalChunkRange.of(server, player, be, eye, r, span) ?: continue

            if (range.level === home) continue

            PortalChunkRange.ticket(range)
            range.level.resetEmptyTime()

            val w = out.getOrPut(range.level.dimension()) { Wanted(range.level, range.focus) }
            PortalChunkRange.forEachChunk(range) { key, d, isFar ->
                if (isFar) FarChunkLoader.want(w.far, key, d)
                val old = w.chunks[key]
                if (old == null || d < old) w.chunks[key] = d
            }
        }
        for (w in out.values) FarChunkLoader.request(player, w.level, w.far, refreshTickets)

        for ([level, n] in nested) {
            if (level === home) continue
            val w = out.getOrPut(level.dimension()) { Wanted(level, n.focus) }
            for ([key, d] in n.chunks) {
                val old = w.chunks[key]
                if (old == null || d < old) w.chunks[key] = d
            }
        }
        return out
    }
}