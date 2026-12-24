package dev.dominiklol.brokenportals.impl.far

import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimSender
import dev.dominiklol.brokenportals.impl.interact.PortalMenus
import dev.dominiklol.brokenportals.impl.mixin.features.portal.ChunkMapEntitiesAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.TrackedEntityInvoker
import dev.dominiklol.brokenportals.impl.viewing.PortalViewingServer
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import it.unimi.dsi.fastutil.longs.LongSet
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.TicketType
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.util.*
import kotlin.math.max

object FarChunkSender {
    const val INTERVAL = 5

    @JvmField
    val TICKET: TicketType<ChunkPos> = TicketType.create("bp_portal_far", Comparator.comparingLong(ChunkPos::toLong), 100)

    private class State(val player: ServerPlayer, val level: ServerLevel) {
        val sent = LongOpenHashSet()
    }

    private val states = HashMap<UUID, State>()

    fun init() {
        PlatformUtil.onServerTickEnd(::tick)
        PlatformUtil.onPlayerLoggedOut {
            states.remove(it.uuid)
            CrossDimSender.forget(it.uuid)
            PortalMenus.forget(it.uuid)
        }
    }

    @JvmStatic
    fun farViewers(level: ServerLevel, pos: ChunkPos): List<ServerPlayer> {
        if (states.isEmpty()) return emptyList()
        val key = pos.toLong()
        var out: MutableList<ServerPlayer>? = null
        for (st in states.values) {
            if (st.level === level && st.sent.contains(key)) {
                if (out == null) out = ArrayList(2)
                out += st.player
            }
        }
        return out ?: emptyList()
    }

    private fun tick(server: MinecraftServer) {
        if (!FarChunks.active || server.tickCount % INTERVAL != 0) return
        for (player in server.playerList.players) update(server, player)
    }

    @JvmStatic
    fun refreshNow(player: ServerPlayer) {
        if (!FarChunks.active) return
        update(player.server, player, budget = Int.MAX_VALUE)
    }

    private const val TICKET_REFRESH = 20

    private fun update(server: MinecraftServer, player: ServerPlayer, budget: Int = FarChunks.chunksPerPass) {
        PortalRoutes.sync(player)
        var left = budget
        val level = player.serverLevel()
        var st = states[player.uuid]

        if (st == null || st.player !== player || st.level !== level) {
            st = State(player, level)
            states[player.uuid] = st
        }

        val refreshTickets = budget == Int.MAX_VALUE || server.tickCount % TICKET_REFRESH == 0
        val viewed = viewedPortals(server, player, level)
        val nested = NestedPortalChunks.collect(server, player, level, viewed, refreshTickets)
        val view = player.chunkTrackingView
        val wanted = wanted(server, player, level, viewed, nested[level], refreshTickets)

        val it = st.sent.iterator()
        while (it.hasNext()) {
            val p = it.nextLong()
            val x = ChunkPos.getX(p)
            val z = ChunkPos.getZ(p)

            if (view.contains(x, z)) {
                it.remove()
            } else if (!wanted.containsKey(p)) {
                player.connection.send(ClientboundForgetLevelChunkPacket(ChunkPos(x, z)))
                it.remove()
            }
        }

        if (left > 0) {
            var keys = LongArray(16)
            var n = 0
            val iter = wanted.long2IntEntrySet().fastIterator()

            while (iter.hasNext()) {
                val p = iter.next().longKey
                if (st.sent.contains(p) || view.contains(ChunkPos.getX(p), ChunkPos.getZ(p))) continue
                if (n == keys.size) keys = keys.copyOf(n * 2)
                keys[n++] = p
            }

            if (n > 0) {
                val order = (0 until n).sortedBy { wanted.get(keys[it]) }
                for (i in order) {
                    if (left <= 0) break
                    val p = keys[i]
                    val x = ChunkPos.getX(p)
                    val z = ChunkPos.getZ(p)
                    val chunk = level.chunkSource.getChunkNow(x, z) ?: continue
                    player.connection.send(ClientboundLevelChunkWithLightPacket(chunk, level.lightEngine, null, null))
                    st.sent.add(p)
                    left--
                    refreshEntities(level, player, x, z)
                }
            }
        }

        CrossDimSender.update(server, player, left, nested)
    }

    private fun viewedPortals(server: MinecraftServer, player: ServerPlayer, level: ServerLevel): List<PortalControllerBlockEntity> {
        val reach = (server.playerList.viewDistance + 1) * 16.0
        val eye = player.eyePosition
        val out = ArrayList<PortalControllerBlockEntity>()

        for (be in ServerPortalRegistry.of(level)) {
            if (be.isRemoved || !be.shouldRender) continue
            if (be.worldAabb.distanceToSqr(eye) > reach * reach) continue
            if (!PortalViewingServer.isViewing(player, be)) continue
            out += be
        }

        out.sortBy { it.worldAabb.distanceToSqr(eye) }
        return out
    }

    private fun refreshEntities(level: ServerLevel, player: ServerPlayer, x: Int, z: Int) {
        val map = (level.chunkSource.chunkMap as ChunkMapEntitiesAccessor).`bp$getEntityMap`()
        val box = AABB(
            x * 16.0, level.minBuildHeight.toDouble(), z * 16.0,
            x * 16.0 + 16, level.maxBuildHeight.toDouble(), z * 16.0 + 16
        )
        for (e in level.getEntities(null as Entity?, box) { true }) {
            (map.get(e.id) as? TrackedEntityInvoker)?.`bp$updatePlayer`(player)
        }
    }

    private const val PORTAL_TICK_RADIUS = 2

    private fun wanted(
        server: MinecraftServer, player: ServerPlayer, level: ServerLevel,
        viewed: List<PortalControllerBlockEntity>, nested: NestedPortalChunks.Want?, refreshTickets: Boolean,
    ): Long2IntOpenHashMap {
        val out = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MAX_VALUE) }
        val viewDist = server.playerList.viewDistance
        val r = FarChunks.radius
        val span = max(r, viewDist)
        val eye = player.eyePosition
        val view = player.chunkTrackingView

        fun want(key: Long, d: Int) {
            if (d < out.get(key)) out.put(key, d)
        }

        for (be in viewed) {
            val own = ChunkPos(be.blockPos)
            if (refreshTickets) level.chunkSource.addRegionTicket(TICKET, own, PORTAL_TICK_RADIUS, own)
            if (!view.contains(own.x, own.z)) want(own.toLong(), 0)

            val range = PortalChunkRange.of(server, player, be, eye, r, span) ?: continue
            if (range.level !== level) continue
            if (refreshTickets) PortalChunkRange.ticket(range, r)
            PortalChunkRange.forEachChunk(range, ::want)
        }

        nested?.forEach { key, d -> if (!view.contains(ChunkPos.getX(key), ChunkPos.getZ(key))) want(key, d) }
        return out
    }

    fun sentIn(player: ServerPlayer, level: ServerLevel): LongSet {
        val st = states[player.uuid] ?: return LongOpenHashSet()
        return if (st.player === player && st.level === level) LongOpenHashSet(st.sent) else LongOpenHashSet()
    }

    fun adopt(player: ServerPlayer, level: ServerLevel, chunks: LongSet) {
        states[player.uuid] = State(player, level).also { it.sent.addAll(chunks) }
    }

    @JvmStatic
    fun isFarSent(player: ServerPlayer, chunkX: Int, chunkZ: Int): Boolean {
        val st = states[player.uuid] ?: return false
        return st.player === player && st.sent.contains(ChunkPos.asLong(chunkX, chunkZ))
    }
}