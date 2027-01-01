package dev.dominiklol.brokenportals.impl.far

import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimSender
import dev.dominiklol.brokenportals.impl.crossdim.SeamlessDimServer
import dev.dominiklol.brokenportals.impl.interact.PortalMenus
import dev.dominiklol.brokenportals.impl.mixin.features.portal.ChunkMapEntitiesAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.TrackedEntityInvoker
import dev.dominiklol.brokenportals.impl.viewing.PortalViewingServer
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import it.unimi.dsi.fastutil.longs.LongSet
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket
import dev.dominiklol.brokenportals.impl.compat.sable.SablePortalMount
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.TicketType
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.util.*
import kotlin.math.max

object FarChunkSender {
    const val INTERVAL = 5

    @JvmField
    val TICKET: TicketType<ChunkPos> = TicketType.create("bp_portal_far", Comparator.comparingLong(ChunkPos::toLong), 100)

    private class State(val player: ServerPlayer, val level: ServerLevel) {
        val sent = LongOpenHashSet()

        var queue: List<Long> = emptyList()
        var next = 0

        val full = HashSet<PortalControllerBlockEntity>()

        val seenUntil = Long2IntOpenHashMap()
    }

    private val states = HashMap<UUID, State>()

    fun init() {
        PlatformUtil.onServerTickEnd(::tick)
        PlatformUtil.onPlayerLoggedOut {
            states.remove(it.uuid)
            CrossDimSender.forget(it.uuid)
            SeamlessDimServer.forget(it.uuid)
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
        if (!FarChunks.active) return
        val players = server.playerList.players
        if (players.isEmpty()) return

        for (player in players) {
            val time = server.tickCount + player.id
            if (time % INTERVAL == 0) update(server, player, time % TICKET_REFRESH == 0)
        }

        val deadline = System.nanoTime() + (FarChunks.sendMillisPerTick * 1e6).toLong()
        for (i in players.indices) {
            val player = players[(i + server.tickCount) % players.size]
            send(player, ChunkBudget(if (FarChunks.busy(player)) 1 else FarChunks.chunksPerTick, deadline))
        }
    }

    private const val REFRESH_CHUNKS = 81

    @JvmStatic
    @JvmOverloads
    fun refreshNow(player: ServerPlayer, budget: Int = REFRESH_CHUNKS) {
        if (!FarChunks.active) return
        update(player.server, player, refreshTickets = true)
        send(player, ChunkBudget(budget))
    }

    private fun send(player: ServerPlayer, budget: ChunkBudget) {
        sendQueued(player, budget)
        CrossDimSender.sendQueued(player, budget)
    }

    private const val TICKET_REFRESH = 20

    private const val SEEN_TICKS = 100

    private const val UNLOADS_PER_PASS = 32

    private fun update(server: MinecraftServer, player: ServerPlayer, refreshTickets: Boolean) {
        PortalRoutes.sync(player)
        val level = player.serverLevel()
        var st = states[player.uuid]
        var refresh = refreshTickets

        if (st == null || st.player !== player || st.level !== level) {
            st = State(player, level)
            states[player.uuid] = st
            refresh = true
        }

        val viewed = viewedPortals(server, player, level)
        chooseFull(st, viewed, player.eyePosition)
        val nested = NestedPortalChunks.collect(server, player, viewed, refresh)
        val view = player.chunkTrackingView
        val wanted = wanted(server, player, level, st.full, viewed, nested[level], refresh)

        val now = server.tickCount

        val old = st.seenUntil.long2IntEntrySet().fastIterator()
        while (old.hasNext()) if (old.next().intValue < now) old.remove()

        val seen = wanted.keys.iterator()
        while (seen.hasNext()) st.seenUntil.put(seen.nextLong(), now + SEEN_TICKS)

        var unloads = UNLOADS_PER_PASS
        val it = st.sent.iterator()
        while (it.hasNext()) {
            val p = it.nextLong()
            val x = ChunkPos.getX(p)
            val z = ChunkPos.getZ(p)

            if (view.contains(x, z)) {
                it.remove()
            } else if (!wanted.containsKey(p)) {
                val chunk = ChunkPos(x, z)
                if (!SablePortalMount.isPlot(level, chunk)) {
                    if (unloads-- <= 0) continue
                    player.connection.send(ClientboundForgetLevelChunkPacket(chunk))
                }
                it.remove()
            }
        }

        val missing = Long2IntOpenHashMap()
        val entries = wanted.long2IntEntrySet().fastIterator()
        while (entries.hasNext()) {
            val e = entries.next()
            val p = e.longKey
            if (st.sent.contains(p) || view.contains(ChunkPos.getX(p), ChunkPos.getZ(p))) continue
            if (!SablePortalMount.isPlot(level, ChunkPos(p))) missing.put(p, e.intValue)
        }
        st.queue = FarChunkLoader.inOrder(missing)
        st.next = 0

        CrossDimSender.update(server, player, st.full, refresh, nested)
    }

    private fun sendQueued(player: ServerPlayer, budget: ChunkBudget) {
        val level = player.serverLevel()
        val st = states[player.uuid] ?: return
        if (st.player !== player || st.level !== level) return
        val view = player.chunkTrackingView

        while (st.next < st.queue.size && !budget.spent) {
            val p = st.queue[st.next++]
            val x = ChunkPos.getX(p)
            val z = ChunkPos.getZ(p)

            if (st.sent.contains(p) || view.contains(x, z)) continue

            val chunk = level.chunkSource.getChunkNow(x, z) ?: continue

            player.connection.send(ClientboundLevelChunkWithLightPacket(chunk, level.lightEngine, null, null))
            st.sent.add(p)
            budget.use()
            refreshEntities(level, player, x, z)
        }
    }

    private const val KEEP_FULL = 0.6

    private fun chooseFull(st: State, viewed: List<PortalControllerBlockEntity>, eye: Vec3) {
        val chosen = viewed.sortedBy {
            it.worldAabb.distanceToSqr(eye) * if (it in st.full) KEEP_FULL * KEEP_FULL else 1.0
        }.take(FarChunks.fullPortals)
        st.full.clear()
        st.full.addAll(chosen)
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
        server: MinecraftServer, player: ServerPlayer, level: ServerLevel, full: Set<PortalControllerBlockEntity>,
        viewed: List<PortalControllerBlockEntity>, nested: NestedPortalChunks.Want?, refreshTickets: Boolean,
    ): Long2IntOpenHashMap {
        val out = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MAX_VALUE) }
        val viewDist = server.playerList.viewDistance
        val fullRadius = FarChunks.fullRadius(player)
        val span = max(fullRadius, viewDist)
        val eye = player.eyePosition
        val view = player.chunkTrackingView

        val far = Long2IntOpenHashMap()

        fun want(key: Long, d: Int) {
            if (d < out.get(key)) out.put(key, d)
        }

        for (be in viewed) {
            val own = ChunkPos(net.minecraft.core.BlockPos.containing(be.controllerCenter))
            if (refreshTickets) level.chunkSource.addRegionTicket(TICKET, own, PORTAL_TICK_RADIUS, own)
            if (!view.contains(own.x, own.z)) want(own.toLong(), 0)

            val r = if (be in full) fullRadius else FarChunks.nearRadius
            val range = PortalChunkRange.of(server, player, be, eye, r, span) ?: continue
            if (range.level !== level) continue
            if (refreshTickets) PortalChunkRange.ticket(range)
            PortalChunkRange.forEachChunk(range) { key, d, isFar ->
                want(key, d)
                if (isFar && !view.contains(ChunkPos.getX(key), ChunkPos.getZ(key))) {
                    FarChunkLoader.want(far, key, d)
                }
            }
        }
        FarChunkLoader.request(player, level, far, refreshTickets)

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
    fun isWanted(player: ServerPlayer, chunkX: Int, chunkZ: Int): Boolean {
        val st = states[player.uuid] ?: return false
        return st.player === player && st.level === player.level() && st.seenUntil.containsKey(ChunkPos.asLong(chunkX, chunkZ))
    }

    @JvmStatic
    fun isFarSent(player: ServerPlayer, chunkX: Int, chunkZ: Int): Boolean {
        val st = states[player.uuid] ?: return false
        return st.player === player && st.sent.contains(ChunkPos.asLong(chunkX, chunkZ))
    }
}