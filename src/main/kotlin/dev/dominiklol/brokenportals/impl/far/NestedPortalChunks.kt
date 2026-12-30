package dev.dominiklol.brokenportals.impl.far

import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.Vec3
import java.util.*
import kotlin.math.max

object NestedPortalChunks {
    @JvmField
    var maxDepth = 3

    @JvmField
    var maxPortals = 16

    @JvmField
    var maxChecks = 512

    private const val DEPTH_PENALTY = 64

    class Want(val level: ServerLevel, val focus: ChunkPos) {
        val chunks = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MAX_VALUE) }

        internal fun add(key: Long, d: Int) {
            if (d < chunks.get(key)) chunks.put(key, d)
        }

        inline fun forEach(action: (key: Long, dist: Int) -> Unit) {
            val it = chunks.long2IntEntrySet().fastIterator()
            while (it.hasNext()) {
                val e = it.next()
                action(e.longKey, e.intValue)
            }
        }
    }

    private class Step(
        val level: ServerLevel, val eye: Vec3, val via: PortalControllerBlockEntity, val depth: Int,
    )

    @JvmStatic
    fun collect(
        server: MinecraftServer,
        player: ServerPlayer,
        viewed: List<PortalControllerBlockEntity>,
        refreshTickets: Boolean,
    ): Map<ServerLevel, Want> {
        if (maxDepth <= 1) return emptyMap()
        val out = IdentityHashMap<ServerLevel, Want>()
        val viewDist = server.playerList.viewDistance
        val reach = (viewDist + 1) * 16.0
        val r = FarChunks.nearRadius
        val span = max(r, viewDist)
        val eye = player.eyePosition

        val queue = ArrayDeque<Step>()
        for (be in viewed) {
            if (queue.size >= maxPortals) break
            next(server, player, be, eye, 2)?.let(queue::add)
        }

        var left = maxPortals
        var checks = maxChecks
        while (left > 0 && checks > 0) {
            val step = queue.pollFirst() ?: break
            for (q in ServerPortalRegistry.of(step.level)) {
                if (left <= 0 || --checks < 0) break
                if (q === step.via || q.isRemoved || !q.shouldRender) continue
                if (q.worldAabb.distanceToSqr(step.eye) > reach * reach) continue
                if (!q.acceptsFrom(step.eye)) continue
                val range = PortalChunkRange.of(server, player, q, step.eye, r, span) ?: continue
                left--

                if (refreshTickets) PortalChunkRange.ticket(range)
                range.level.resetEmptyTime()
                val penalty = (step.depth - 1) * DEPTH_PENALTY

                val own = ChunkPos(net.minecraft.core.BlockPos.containing(q.controllerCenter))
                out.getOrPut(step.level) { Want(step.level, own) }.add(own.toLong(), penalty)

                val w = out.getOrPut(range.level) { Want(range.level, range.focus) }
                PortalChunkRange.forEachChunk(range) { key, d, _ -> w.add(key, d + penalty) }

                if (step.depth < maxDepth) next(server, player, q, step.eye, step.depth + 1)?.let(queue::add)
            }
        }
        return out
    }

    private fun next(server: MinecraftServer, player: ServerPlayer, be: PortalControllerBlockEntity, eye: Vec3, depth: Int): Step? {
        val partner = PortalRoutes.partner(server, be, player) ?: return null
        val t = be.transformTo(partner) ?: return null
        val level = partner.level as? ServerLevel ?: return null
        return Step(level, t.point(eye), partner, depth)
    }
}