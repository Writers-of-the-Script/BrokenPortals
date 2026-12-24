package dev.dominiklol.brokenportals.impl.client.compat.sodium

import it.unimi.dsi.fastutil.longs.Long2ReferenceMap
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection
import net.caffeinemc.mods.sodium.client.render.chunk.lists.RenderSectionVisitor
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.GraphDirection
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.GraphDirectionSet
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.VisibilityEncoding
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.util.Mth
import net.minecraft.world.level.Level
import dev.dominiklol.brokenportals.api.PortalPlane
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal object PortalOcclusionCuller {
    private val incoming = Reference2IntOpenHashMap<RenderSection>()
    private val seeds = ReferenceOpenHashSet<RenderSection>()
    private val queue = ArrayDeque<RenderSection>()

    private val UP_DOWN_OCCLUDED = (1L shl VisibilityEncoding.bit(GraphDirection.DOWN, GraphDirection.UP)) or
        (1L shl VisibilityEncoding.bit(GraphDirection.UP, GraphDirection.DOWN))
    private val NORTH_SOUTH_OCCLUDED = (1L shl VisibilityEncoding.bit(GraphDirection.NORTH, GraphDirection.SOUTH)) or
        (1L shl VisibilityEncoding.bit(GraphDirection.SOUTH, GraphDirection.NORTH))
    private val WEST_EAST_OCCLUDED = (1L shl VisibilityEncoding.bit(GraphDirection.WEST, GraphDirection.EAST)) or
        (1L shl VisibilityEncoding.bit(GraphDirection.EAST, GraphDirection.WEST))

    fun findVisible(
        visitor: RenderSectionVisitor,
        sections: Long2ReferenceMap<RenderSection>,
        level: Level,
        viewport: Viewport,
        exit: PortalPlane,
        searchDistance: Float,
    ): Boolean {
        val t = viewport.transform
        val axis = exit.axis
        val plane = exit.center.get(axis)
        val camOnAxis = when (axis) {
            Direction.Axis.X -> t.x
            Direction.Axis.Y -> t.y
            Direction.Axis.Z -> t.z
        }
        val camSide = camOnAxis - plane
        if (abs(camSide) < 1e-6) return false
        val camPositive = camSide > 0.0

        val towardCamera = when (axis) {
            Direction.Axis.X -> if (camPositive) GraphDirection.EAST else GraphDirection.WEST
            Direction.Axis.Y -> if (camPositive) GraphDirection.UP else GraphDirection.DOWN
            Direction.Axis.Z -> if (camPositive) GraphDirection.SOUTH else GraphDirection.NORTH
        }

        fun axisCoord(s: RenderSection) = when (axis) {
            Direction.Axis.X -> s.chunkX
            Direction.Axis.Y -> s.chunkY
            Direction.Axis.Z -> s.chunkZ
        }

        fun onCameraSide(s: RenderSection): Boolean {
            val min = axisCoord(s) * 16.0
            return if (camPositive) min >= plane else min + 16.0 <= plane
        }

        incoming.clear()
        seeds.clear()
        queue.clear()

        val seedCoord = Mth.floor(plane + if (camPositive) -1e-3 else 1e-3) shr 4
        val origin = viewport.chunkCoord
        val reach = Mth.ceil(searchDistance / 16f) + 1
        val box = exit.box

        fun lateral(a: Direction.Axis, originCoord: Int, lo: Double, hi: Double): IntRange {
            var from = max(Mth.floor(lo) shr 4, originCoord - reach)
            var to = min(Mth.floor(hi - 1e-6) shr 4, originCoord + reach)
            if (a == Direction.Axis.Y) {
                from = max(from, level.minSection)
                to = min(to, level.maxSection - 1)
            }
            return from..to
        }

        if (axis == Direction.Axis.Y && (seedCoord < level.minSection || seedCoord >= level.maxSection)) return true

        val (ua, va) = when (axis) {
            Direction.Axis.X -> Direction.Axis.Y to Direction.Axis.Z
            Direction.Axis.Y -> Direction.Axis.X to Direction.Axis.Z
            Direction.Axis.Z -> Direction.Axis.X to Direction.Axis.Y
        }
        fun originOn(a: Direction.Axis) = when (a) {
            Direction.Axis.X -> origin.x
            Direction.Axis.Y -> origin.y
            Direction.Axis.Z -> origin.z
        }

        for (u in lateral(ua, originOn(ua), box.min(ua), box.max(ua))) {
            for (v in lateral(va, originOn(va), box.min(va), box.max(va))) {
                val key = when (axis) {
                    Direction.Axis.X -> SectionPos.asLong(seedCoord, u, v)
                    Direction.Axis.Y -> SectionPos.asLong(u, seedCoord, v)
                    Direction.Axis.Z -> SectionPos.asLong(u, v, seedCoord)
                }
                val s = sections.get(key) ?: continue
                if (!viewport.isBoxVisible(s.centerX, s.centerY, s.centerZ)) continue
                seeds.add(s)
                incoming.put(s, GraphDirectionSet.NONE)
                queue.addLast(s)
            }
        }

        while (queue.isNotEmpty()) {
            val s = queue.removeFirst()
            if (!withinDistance(viewport, s, searchDistance) || !viewport.isBoxVisible(s.centerX, s.centerY, s.centerZ)) continue

            visitor.visit(s)

            val seed = s in seeds
            var connections = when {
                !s.isBuilt -> GraphDirectionSet.ALL
                seed -> VisibilityEncoding.getConnections(s.visibilityData)
                else -> VisibilityEncoding.getConnections(s.visibilityData and angleMask(viewport, s), incoming.getInt(s))
            }
            connections = connections and outwardDirections(origin, s) and s.adjacentMask
            if (seed) connections = connections and GraphDirectionSet.of(towardCamera).inv()
            if (connections == GraphDirectionSet.NONE) continue

            for (dir in 0 until GraphDirection.COUNT) {
                if (!GraphDirectionSet.contains(connections, dir)) continue
                val n = s.getAdjacent(dir) ?: continue
                if (onCameraSide(n)) continue
                val enteredFrom = GraphDirectionSet.of(GraphDirection.opposite(dir))
                if (incoming.containsKey(n)) {
                    incoming.put(n, incoming.getInt(n) or enteredFrom)
                } else {
                    incoming.put(n, enteredFrom)
                    queue.addLast(n)
                }
            }
        }

        incoming.clear()
        seeds.clear()
        return true
    }

    private fun angleMask(viewport: Viewport, s: RenderSection): Long {
        val t = viewport.transform
        val dx = abs(t.x - s.centerX)
        val dy = abs(t.y - s.centerY)
        val dz = abs(t.z - s.centerZ)
        var mask = 0L
        if (dx > dy || dz > dy) mask = mask or UP_DOWN_OCCLUDED
        if (dx > dz || dy > dz) mask = mask or NORTH_SOUTH_OCCLUDED
        if (dy > dx || dz > dx) mask = mask or WEST_EAST_OCCLUDED
        return mask.inv()
    }

    private fun outwardDirections(origin: SectionPos, s: RenderSection): Int {
        var planes = 0
        if (s.chunkX <= origin.x) planes = planes or (1 shl GraphDirection.WEST)
        if (s.chunkX >= origin.x) planes = planes or (1 shl GraphDirection.EAST)
        if (s.chunkY <= origin.y) planes = planes or (1 shl GraphDirection.DOWN)
        if (s.chunkY >= origin.y) planes = planes or (1 shl GraphDirection.UP)
        if (s.chunkZ <= origin.z) planes = planes or (1 shl GraphDirection.NORTH)
        if (s.chunkZ >= origin.z) planes = planes or (1 shl GraphDirection.SOUTH)
        return planes
    }

    private fun withinDistance(viewport: Viewport, s: RenderSection, maxDistance: Float): Boolean {
        val c = viewport.transform
        val ox = s.originX - c.intX
        val oy = s.originY - c.intY
        val oz = s.originZ - c.intZ
        val dx = nearestToZero(ox - 1, ox + 17) - c.fracX
        val dy = nearestToZero(oy - 1, oy + 17) - c.fracY
        val dz = nearestToZero(oz - 1, oz + 17) - c.fracZ
        return dx * dx + dz * dz < maxDistance * maxDistance && abs(dy) < maxDistance
    }

    private fun nearestToZero(min: Int, max: Int): Int = when {
        min > 0 -> min
        max < 0 -> max
        else -> 0
    }
}