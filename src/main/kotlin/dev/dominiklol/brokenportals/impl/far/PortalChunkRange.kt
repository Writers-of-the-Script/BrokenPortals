package dev.dominiklol.brokenportals.impl.far

import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.max
import kotlin.math.min

internal object PortalChunkRange {
    private const val PARTNER_TICK_RADIUS = 1

    class Range(
        val level: ServerLevel,
        val dest: ChunkPos,
        val focus: ChunkPos,
        val x0: Int, val x1: Int,
        val z0: Int, val z1: Int,
    )

    fun of(server: MinecraftServer, player: ServerPlayer, be: PortalControllerBlockEntity, eye: Vec3, r: Int, span: Int): Range? {
        val route = PortalRoutes.destination(server, be, player) ?: return null
        val dest = route.pos()
        val target = server.getLevel(route.dimension()) ?: return null

        val partner = PortalRoutes.partner(server, be, player)

        val focus = partner
            ?.let { p -> be.transformTo(p)?.point(closestPoint(be.worldAabb, eye)) }
            ?: Vec3.atCenterOf(dest)
        val fc = ChunkPos(BlockPos.containing(focus))
        val exit = partner?.worldAabb ?: AABB(dest)

        val x0 = max(SectionPos.posToSectionCoord(exit.minX) - r, fc.x - span)
        val x1 = min(SectionPos.posToSectionCoord(exit.maxX) + r, fc.x + span)
        val z0 = max(SectionPos.posToSectionCoord(exit.minZ) - r, fc.z - span)
        val z1 = min(SectionPos.posToSectionCoord(exit.maxZ) + r, fc.z + span)

        return Range(target, ChunkPos(dest), fc, x0, x1, z0, z1)
    }

    fun ticket(range: Range, r: Int) {
        val source = range.level.chunkSource
        source.addRegionTicket(FarChunkSender.TICKET, range.dest, PARTNER_TICK_RADIUS, range.dest)

        val sim = FarChunks.simulationRadius

        if (sim > 0) source.addRegionTicket(FarChunkSender.TICKET, range.focus, sim + 2, range.focus)

        if (range.x0 > range.x1 || range.z0 > range.z1) return

        val step = 2 * r + 1
        forEachStride(range.x0 + r, range.x1 - r, step) { tx ->
            forEachStride(range.z0 + r, range.z1 - r, step) { tz ->
                val c = ChunkPos(tx, tz)
                source.addRegionTicket(FarChunkSender.TICKET, c, r, c)
            }
        }
    }

    inline fun forEachChunk(range: Range, action: (key: Long, dist: Int) -> Unit) {
        action(range.dest.toLong(), 0)
        for (x in range.x0..range.x1) {
            val dx = x - range.focus.x
            for (z in range.z0..range.z1) {
                val dz = z - range.focus.z
                action(ChunkPos.asLong(x, z), dx * dx + dz * dz)
            }
        }
    }

    fun closestPoint(box: AABB, p: Vec3) = Vec3(
        p.x.coerceIn(box.minX, box.maxX),
        p.y.coerceIn(box.minY, box.maxY),
        p.z.coerceIn(box.minZ, box.maxZ),
    )

    private inline fun forEachStride(from: Int, to: Int, step: Int, action: (Int) -> Unit) {
        if (to <= from) {
            action(from)
            return
        }
        var v = from
        while (v < to) {
            action(v)
            v += step
        }
        action(to)
    }
}