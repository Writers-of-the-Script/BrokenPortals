package dev.dominiklol.brokenportals.impl.far

import dev.dominiklol.brokenportals.impl.routing.PortalRouteData
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import net.minecraft.core.BlockPos
import dev.dominiklol.brokenportals.impl.compat.sable.SablePortalMount
import dev.dominiklol.brokenportals.impl.compat.sable.ShipLocation
import net.minecraft.core.SectionPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt

internal object PortalChunkRange {
    private const val PARTNER_TICK_RADIUS = 1

    class Range(
        val level: ServerLevel,
        val dest: ChunkPos,
        val focus: ChunkPos,
        val x0: Int, val x1: Int,
        val z0: Int, val z1: Int,
        val near: Area,
        private val exit: Area,
        private val radius: Int,
        private val sight: Sight?,
        val ship: ShipLocation?,
    ) {
        fun wants(x: Int, z: Int): Boolean {
            if (near.contains(x, z)) return true
            val dx = max(0, max(exit.x0 - x, x - exit.x1))
            val dz = max(0, max(exit.z0 - z, z - exit.z1))
            return dx * dx + dz * dz <= radius * (radius + 1)
        }

        fun priority(x: Int, z: Int): Int {
            val dx = x - focus.x
            val dz = z - focus.z
            val hidden = !near.contains(x, z) && sight?.sees(x, z) == false
            return dx * dx + dz * dz + if (hidden) HIDDEN_PENALTY else 0
        }
    }

    class Area(val x0: Int, val x1: Int, val z0: Int, val z1: Int) {
        fun contains(x: Int, z: Int): Boolean = x in x0..x1 && z in z0..z1
    }

    class Sight(private val eye: Vec3, plane: PortalPlane) {
        private val center = plane.center
        private val length = sqrt(plane.normal.x * plane.normal.x + plane.normal.z * plane.normal.z)
        private val nx = if (length > 0.0) plane.normal.x / length else 0.0
        private val nz = if (length > 0.0) plane.normal.z / length else 0.0
        private val side = (eye.x - center.x) * nx + (eye.z - center.z) * nz

        private val everything = length < 0.5 || abs(side) < 1.0

        private val half = plane.quadBox.let { (abs(nz) * it.xsize + abs(nx) * it.zsize) / 2.0 + 1.0 }
        private val ax = center.x + nz * half - eye.x
        private val az = center.z - nx * half - eye.z
        private val bx = center.x - nz * half - eye.x
        private val bz = center.z + nx * half - eye.z
        private val turn = sign(ax * bz - az * bx)

        fun sees(x: Int, z: Int): Boolean {
            if (everything) return true
            val cx = x * 16 + 8.0
            val cz = z * 16 + 8.0
            if (((cx - center.x) * nx + (cz - center.z) * nz) * sign(side) > CHUNK_REACH) return false
            val vx = cx - eye.x
            val vz = cz - eye.z
            return (ax * vz - az * vx) * turn >= -CHUNK_REACH * hypot(ax, az) &&
                (vx * bz - vz * bx) * turn >= -CHUNK_REACH * hypot(bx, bz)
        }
    }

    private const val CHUNK_REACH = 14.0
    private const val HIDDEN_PENALTY = 4096

    fun of(server: MinecraftServer, player: ServerPlayer, be: PortalControllerBlockEntity, eye: Vec3, r: Int, span: Int): Range? {
        val route = PortalRoutes.destination(server, be, player) ?: return null
        val dest = route.pos()
        val target = server.getLevel(route.dimension()) ?: return null

        val partner = PortalRoutes.partner(server, be, player)

        val plot = SablePortalMount.isPlot(target, ChunkPos(dest))
        val ship = if (plot) PortalRouteData.get(server).ship(route) else null
        if (plot && partner == null && ship == null) return null
        val lastSeen = ship?.controller ?: dest
        val terrain = partner?.controllerCenter ?: Vec3.atCenterOf(lastSeen)
        val controllerChunk = ChunkPos(BlockPos.containing(terrain))

        val focus = partner
            ?.let { p -> be.transformTo(p)?.point(closestPoint(be.worldAabb, eye)) }
            ?: terrain
        val fc = ChunkPos(BlockPos.containing(focus))
        val exit = partner?.worldAabb ?: AABB(lastSeen)

        val exitArea = Area(
            SectionPos.posToSectionCoord(exit.minX), SectionPos.posToSectionCoord(exit.maxX),
            SectionPos.posToSectionCoord(exit.minZ), SectionPos.posToSectionCoord(exit.maxZ),
        )

        fun around(radius: Int) = Area(
            max(exitArea.x0 - radius, fc.x - span), min(exitArea.x1 + radius, fc.x + span),
            max(exitArea.z0 - radius, fc.z - span), min(exitArea.z1 + radius, fc.z + span),
        )

        val all = around(r)
        val sight = partner?.let { p -> be.transformTo(p)?.let { Sight(it.point(eye), p.portalPlane) } }

        return Range(target, controllerChunk, fc, all.x0, all.x1, all.z0, all.z1,
            around(min(r, FarChunks.nearRadius)), exitArea, r, sight, ship)
    }

    fun ticket(range: Range) {
        val source = range.level.chunkSource
        source.addRegionTicket(FarChunkSender.TICKET, range.dest, PARTNER_TICK_RADIUS, range.dest)

        range.ship?.forEachChunk { source.addRegionTicket(FarChunkSender.TICKET, it, PARTNER_TICK_RADIUS, it) }

        val sim = FarChunks.simulationRadius

        if (sim > 0) source.addRegionTicket(FarChunkSender.TICKET, range.focus, sim + 2, range.focus)

        val near = range.near
        if (near.x0 > near.x1 || near.z0 > near.z1) return

        val r = FarChunks.nearRadius
        val step = 2 * r + 1
        forEachStride(near.x0 + r, near.x1 - r, step) { tx ->
            forEachStride(near.z0 + r, near.z1 - r, step) { tz ->
                val c = ChunkPos(tx, tz)
                source.addRegionTicket(FarChunkSender.TICKET, c, r, c)
            }
        }
    }

    inline fun forEachChunk(range: Range, action: (key: Long, priority: Int, far: Boolean) -> Unit) {
        action(range.dest.toLong(), 0, false)
        range.ship?.forEachChunk { action(it.toLong(), range.priority(it.x, it.z), false) }
        for (x in range.x0..range.x1) for (z in range.z0..range.z1) {
            if (range.wants(x, z)) action(ChunkPos.asLong(x, z), range.priority(x, z), !range.near.contains(x, z))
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