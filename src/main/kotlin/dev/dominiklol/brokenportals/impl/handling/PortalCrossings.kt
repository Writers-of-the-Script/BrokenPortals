package dev.dominiklol.brokenportals.impl.block

import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.SectionPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

internal object PortalCrossings {
    private const val REBUILD_TICKS = 20L

    private const val MAX_SECTION_SPAN = 4

    private class Index(
        val bySection: Long2ObjectOpenHashMap<MutableList<PortalControllerBlockEntity>>,
        val always: List<PortalControllerBlockEntity>,
        val all: List<PortalControllerBlockEntity>,
        val builtAt: Long,
        val generation: Int,
    ) {
        val isEmpty: Boolean get() = all.isEmpty()
    }

    private val indices = WeakHashMap<ServerLevel, Index>()
    private val lastTick = WeakHashMap<ServerLevel, Long>()
    private var generation = 0

    @JvmStatic
    fun invalidate() {
        generation++
    }

    fun tick(level: ServerLevel) {
        val now = level.gameTime
        if (lastTick[level] == now) return
        lastTick[level] = now

        val index = index(level, now)
        if (index.isEmpty) return

        var hits: ArrayList<Pair<Entity, List<PortalControllerBlockEntity>>>? = null
        val candidates = ArrayList<PortalControllerBlockEntity>()

        for (entity in level.allEntities) {
            if (entity is ServerPlayer || entity.isPassenger || entity.isRemoved) continue
            if (entity.x == entity.xo && entity.y == entity.yo && entity.z == entity.zo) continue

            val h = PortalControllerBlockEntity.crossHeight(entity)
            val from = Vec3(entity.xo, entity.yo + h, entity.zo)
            val to = Vec3(entity.x, entity.y + h, entity.z)

            candidates.clear()
            gather(index, from, to, candidates)
            if (candidates.isEmpty()) continue

            val crossed = candidates.filter { it.crossedBy(from, to) }
            if (crossed.isEmpty()) continue

            val ordered = if (crossed.size == 1) crossed else crossed.sortedBy { crossingT(it, from, to) }
            (hits ?: ArrayList<Pair<Entity, List<PortalControllerBlockEntity>>>().also { hits = it }) += entity to ordered
        }

        hits?.forEach { (entity, portals) ->
            if (entity.isRemoved) return@forEach
            for (portal in portals) {
                if (portal.isRemoved || portal.level !== level) continue
                if (portal.teleportCrossing(entity, level)) break
            }
        }
    }

    private fun crossingT(portal: PortalControllerBlockEntity, from: Vec3, to: Vec3): Double {
        val plane = portal.portalPlane
        val a = plane.signedDistance(from)
        val b = plane.signedDistance(to)
        return if (a == b) 0.0 else a / (a - b)
    }

    private fun gather(index: Index, from: Vec3, to: Vec3, out: MutableList<PortalControllerBlockEntity>) {
        val x0 = SectionPos.posToSectionCoord(min(from.x, to.x))
        val y0 = SectionPos.posToSectionCoord(min(from.y, to.y))
        val z0 = SectionPos.posToSectionCoord(min(from.z, to.z))
        val x1 = SectionPos.posToSectionCoord(max(from.x, to.x))
        val y1 = SectionPos.posToSectionCoord(max(from.y, to.y))
        val z1 = SectionPos.posToSectionCoord(max(from.z, to.z))

        if (x1 - x0 > MAX_SECTION_SPAN || y1 - y0 > MAX_SECTION_SPAN || z1 - z0 > MAX_SECTION_SPAN) {
            out.addAll(index.all)
            return
        }

        out.addAll(index.always)
        val single = x0 == x1 && y0 == y1 && z0 == z1
        for (x in x0..x1) for (y in y0..y1) for (z in z0..z1) {
            val list = index.bySection.get(SectionPos.asLong(x, y, z)) ?: continue
            if (single) {
                out.addAll(list)
            } else {
                for (p in list) if (!out.containsIdentity(p)) out += p
            }
        }
    }

    private fun MutableList<PortalControllerBlockEntity>.containsIdentity(p: PortalControllerBlockEntity): Boolean {
        for (q in this) if (q === p) return true
        return false
    }

    private fun index(level: ServerLevel, now: Long): Index {
        indices[level]?.let { if (it.generation == generation && now - it.builtAt < REBUILD_TICKS) return it }

        val bySection = Long2ObjectOpenHashMap<MutableList<PortalControllerBlockEntity>>()
        val always = ArrayList<PortalControllerBlockEntity>()
        val all = ArrayList<PortalControllerBlockEntity>()

        for (portal in ServerPortalRegistry.of(level)) {
            if (portal.isRemoved || portal.exitOnly) continue
            all += portal
            val box = portal.worldAabb.inflate(PortalControllerBlockEntity.SEARCH_MARGIN)
            if (portal.animating ||
                maxOf(box.xsize, box.ysize, box.zsize) > PortalControllerBlockEntity.MAX_BOX_SEARCH_SIZE
            ) {
                always += portal
                continue
            }
            val x0 = SectionPos.posToSectionCoord(box.minX)
            val y0 = SectionPos.posToSectionCoord(box.minY)
            val z0 = SectionPos.posToSectionCoord(box.minZ)
            val x1 = SectionPos.posToSectionCoord(box.maxX)
            val y1 = SectionPos.posToSectionCoord(box.maxY)
            val z1 = SectionPos.posToSectionCoord(box.maxZ)
            for (x in x0..x1) for (y in y0..y1) for (z in z0..z1) {
                bySection.computeIfAbsent(SectionPos.asLong(x, y, z)) { ArrayList(2) }.add(portal)
            }
        }

        return Index(bySection, always, all, now, generation).also { indices[level] = it }
    }
}