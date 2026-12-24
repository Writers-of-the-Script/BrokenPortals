package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.api.physics.PhysicsPipeline
import dev.ryanhcode.sable.sublevel.ServerSubLevel
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicket
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager
import net.minecraft.core.SectionPos
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.event.game.ServerEvents
import dev.dominiklol.brokenportals.impl.mixin.compat.sable.crossdim.PhysicsChunkTicketManagerAccess
import org.slf4j.LoggerFactory

@Suppress("UnstableApiUsage")
object CrossDimTerrain {
    private const val MARGIN = 2.0

    fun keep(level: ServerLevel, sub: ServerSubLevel, map: SubLevelStraddle.Mapping) {
        val system = SubLevelPhysicsSystem.get(level) ?: return
        val pipeline = system.pipeline
        val manager = system.ticketManager
        val tickets = (manager as Any as PhysicsChunkTicketManagerAccess).`bp$physicsChunks`()
        val now = level.gameTime

        val b = sub.boundingBox()
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var minZ = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE; var maxZ = -Double.MAX_VALUE
        for (i in 0 until 8) {
            val c = map.point(
                Vec3(
                    if (i and 1 == 0) b.minX() else b.maxX(),
                    if (i and 2 == 0) b.minY() else b.maxY(),
                    if (i and 4 == 0) b.minZ() else b.maxZ(),
                )
            )
            minX = minOf(minX, c.x); minY = minOf(minY, c.y); minZ = minOf(minZ, c.z)
            maxX = maxOf(maxX, c.x); maxY = maxOf(maxY, c.y); maxZ = maxOf(maxZ, c.z)
        }

        val x0 = SectionPos.posToSectionCoord(minX - MARGIN)
        val x1 = SectionPos.posToSectionCoord(maxX + MARGIN)
        val z0 = SectionPos.posToSectionCoord(minZ - MARGIN)
        val z1 = SectionPos.posToSectionCoord(maxZ + MARGIN)
        val y0 = maxOf(level.minSection, SectionPos.posToSectionCoord(minY - MARGIN))
        val y1 = minOf(level.maxSection - 1, SectionPos.posToSectionCoord(maxY + MARGIN))
        if ((x1 - x0 + 1).toLong() * (z1 - z0 + 1) * (y1 - y0 + 1) > MAX_SECTIONS) return
        forceTicking(level, x0, x1, z0, z1, now)

        var notTicking = 0
        var tracked = 0
        for (cx in x0..x1) for (cz in z0..z1) {
            if (!PhysicsChunkTicketManager.isChunkLoadedEnough(level, cx, cz)) { notTicking++; continue }
            val chunk = level.chunkSource.getChunkNow(cx, cz) ?: continue
            for (sy in y0..y1) {
                val pos = SectionPos.of(cx, sy, cz)
                val ticket = tickets[pos]
                if (ticket != null) {
                    if (ticket.lastInhabitedTick() < now) ticket.setLastInhabitedTick(now)
                } else {
                    manager.addSectionIfNotTracked(level, chunk.getSection(level.getSectionIndexFromSectionY(sy)), pos, pipeline)
                }
                tracked++
            }
        }
        if (debug && now % 20L == 0L) {
            LOG.info(
                "[crossdim terrain] {} image of {}: chunks {}..{} x {}..{}, sections y {}..{}; {} chunk(s) not ticking yet, {} section(s) in physics",
                level.dimension().location(), sub.uniqueId, x0, x1, z0, z1, y0, y1, notTicking, tracked,
            )
        }
    }

    @JvmField
    var debug = false

    private val LOG = LoggerFactory.getLogger("Portal/CrossDimTerrain")

    @JvmStatic
    fun enrollImages(level: ServerLevel, pipeline: PhysicsPipeline, tickets: MutableMap<SectionPos, PhysicsChunkTicket>) {
        val images = SubLevelStraddle.imagesInto(level)
        if (images.isEmpty()) return
        val now = level.gameTime
        for ((sub, map) in images) {
            val b = sub.boundingBox()
            var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var minZ = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE; var maxZ = -Double.MAX_VALUE
            for (i in 0 until 8) {
                val c = map.point(
                    Vec3(
                        if (i and 1 == 0) b.minX() else b.maxX(),
                        if (i and 2 == 0) b.minY() else b.maxY(),
                        if (i and 4 == 0) b.minZ() else b.maxZ(),
                    )
                )
                minX = minOf(minX, c.x); minY = minOf(minY, c.y); minZ = minOf(minZ, c.z)
                maxX = maxOf(maxX, c.x); maxY = maxOf(maxY, c.y); maxZ = maxOf(maxZ, c.z)
            }
            val x0 = SectionPos.posToSectionCoord(minX - MARGIN)
            val x1 = SectionPos.posToSectionCoord(maxX + MARGIN)
            val z0 = SectionPos.posToSectionCoord(minZ - MARGIN)
            val z1 = SectionPos.posToSectionCoord(maxZ + MARGIN)
            val y0 = maxOf(level.minSection, SectionPos.posToSectionCoord(minY - MARGIN))
            val y1 = minOf(level.maxSection - 1, SectionPos.posToSectionCoord(maxY + MARGIN))
            if ((x1 - x0 + 1).toLong() * (z1 - z0 + 1) * (y1 - y0 + 1) > MAX_SECTIONS) continue
            forceTicking(level, x0, x1, z0, z1, now)

            var added = 0
            var held = 0
            for (cx in x0..x1) for (cz in z0..z1) {
                if (!PhysicsChunkTicketManager.isChunkLoadedEnough(level, cx, cz)) continue
                val chunk = level.chunkSource.getChunkNow(cx, cz) ?: continue
                for (sy in y0..y1) {
                    val pos = SectionPos.of(cx, sy, cz)
                    var ticket = tickets[pos]
                    if (ticket == null) {
                        pipeline.handleChunkSectionAddition(chunk.getSection(level.getSectionIndexFromSectionY(sy)), cx, sy, cz, false)
                        ticket = PhysicsChunkTicket(pos, now, null)
                        tickets[pos] = ticket
                        added++
                    }
                    ticket.setLastInhabitedTick(now)
                    held++
                }
            }
            if (debug && now % 20L == 0L) {
                LOG.info("[crossdim terrain] {} (own update) image of {}: {} section(s) in physics, {} added now", level.dimension().location(), sub.uniqueId, held, added)
            }
        }
    }

    private const val MAX_SECTIONS = 4096L

    fun keepSource(level: ServerLevel, sub: ServerSubLevel) {
        val b = sub.boundingBox()
        forceTicking(
            level,
            SectionPos.posToSectionCoord(b.minX() - MARGIN), SectionPos.posToSectionCoord(b.maxX() + MARGIN),
            SectionPos.posToSectionCoord(b.minZ() - MARGIN), SectionPos.posToSectionCoord(b.maxZ() + MARGIN),
            level.gameTime,
        )
    }

    private class Forced(val level: ServerLevel, val pos: ChunkPos, var lastTick: Long)

    private val forced = HashMap<Pair<ResourceKey<Level>, Long>, Forced>()

    private const val RELEASE_TICKS = 100L
    private const val MAX_CHUNKS = 256L

    private var hooked = false

    private fun forceTicking(level: ServerLevel, x0: Int, x1: Int, z0: Int, z1: Int, now: Long) {
        if ((x1 - x0 + 1).toLong() * (z1 - z0 + 1) > MAX_CHUNKS) return
        hook()
        val dim = level.dimension()
        for (cx in x0..x1) for (cz in z0..z1) {
            val key = dim to ChunkPos.asLong(cx, cz)
            val mine = forced[key]
            if (mine != null) {
                mine.lastTick = now
                continue
            }
            if (PhysicsChunkTicketManager.isChunkLoadedEnough(level, cx, cz)) continue
            val pos = ChunkPos(cx, cz)
            level.chunkSource.updateChunkForced(pos, true)
            forced[key] = Forced(level, pos, now)
        }
    }

    private fun hook() {
        if (hooked) return
        hooked = true
        ServerEvents.TICK_END.on { release(server) }
        ServerEvents.STOP.on { forced.clear() }
    }

    private fun release(server: MinecraftServer) {
        if (forced.isEmpty()) return
        val it = forced.values.iterator()
        while (it.hasNext()) {
            val f = it.next()
            if (f.level.gameTime - f.lastTick <= RELEASE_TICKS) continue
            if (server.isRunning) f.level.chunkSource.updateChunkForced(f.pos, false)
            it.remove()
        }
    }
}
