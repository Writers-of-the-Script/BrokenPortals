package dev.dominiklol.brokenportals.impl.client.light

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.server.PortalFluids
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.LightTexture
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.util.Mth
import net.minecraft.world.level.BlockAndTintGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.LightLayer
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.util.*
import kotlin.math.max

object PortalLight {
    @JvmField
    var enabled = true

    @JvmField
    var refreshTicks = 10

    @JvmField
    var debug = false

    private val LOGGER = LogUtils.getLogger()

    @Volatile
    private var hits = 0

    @Volatile
    private var unknownLevel = 0

    @JvmField
    var maxOpeningCells = 4096

    @JvmField
    var maxNewPerTick = 24

    @Volatile
    private var snapshot: Map<Level, Long2IntOpenHashMap> = emptyMap()

    private val contributions = WeakHashMap<PortalControllerBlockEntity, Long2IntOpenHashMap>()

    private var tickCounter = 0L

    fun init() {
        PlatformUtil.onClientTickEnd { tick() }
    }

    @JvmStatic
    fun levelOf(getter: BlockAndTintGetter): Level? = when (getter) {
        is Level -> getter
        is PortalLightLevel -> getter.`bp$portalLevel`()
        else -> null
    }

    @JvmStatic
    fun apply(getter: BlockAndTintGetter, pos: BlockPos, packed: Int): Int {
        val snap = snapshot
        if (snap.isEmpty()) return packed
        val level = levelOf(getter)
        if (level == null) {
            if (debug) unknownLevel++
            return packed
        }
        val v = snap[level]?.get(pos.asLong()) ?: return packed
        if (v == 0) return packed
        if (debug) hits++
        val block = max(LightTexture.block(packed), v and 0xF)
        val sky = max(LightTexture.sky(packed), (v shr 4) and 0xF)
        return LightTexture.pack(block, sky)
    }

    @JvmStatic
    fun blockAt(level: Level, pos: BlockPos, current: Int): Int {
        val v = snapshot[level]?.get(pos.asLong()) ?: return current
        return max(current, v and 0xF)
    }

    @JvmStatic
    fun skyAt(level: Level, pos: BlockPos, current: Int): Int {
        val v = snapshot[level]?.get(pos.asLong()) ?: return current
        return max(current, (v shr 4) and 0xF)
    }

    @JvmStatic
    fun refresh() {
        contributions.clear()
    }

    @JvmStatic
    fun refresh(be: PortalControllerBlockEntity) {
        contributions.remove(be)
    }

    private fun tick() {
        val mc = Minecraft.getInstance()
        tickCounter++

        if (!enabled) {
            if (snapshot.isNotEmpty() || contributions.isNotEmpty()) {
                contributions.clear()
                publish(mc, emptyMap(), snapshot.keys)
            }
            return
        }

        val cam = mc.gameRenderer.mainCamera.position
        val reach = (mc.options.renderDistance().get() + 1) * 16.0
        val levels = LinkedHashSet<ClientLevel>()
        mc.level?.let { levels += it }
        levels += ClientDimensions.allLevels()

        val slots = refreshTicks.coerceAtLeast(1)
        val slot = (tickCounter % slots).toInt()
        val prior = snapshot
        var dirty = false
        var newLeft = maxNewPerTick

        val active = IdentityHashMap<Level, MutableList<PortalControllerBlockEntity>>()
        val activeSet = Collections.newSetFromMap(IdentityHashMap<PortalControllerBlockEntity, Boolean>())

        for (level in levels) {
            val list = ArrayList<PortalControllerBlockEntity>()
            val home = level === mc.level
            for (a in ClientPortalRegistry.snapshot(level)) {
                if (a.isRemoved || !a.shouldRender) continue
                if (home && a.worldAabb.distanceToSqr(cam) > reach * reach) continue
                list += a
                activeSet += a

                val old = contributions[a]
                if (old == null) {
                    if (newLeft <= 0) continue
                    newLeft--
                } else if (Math.floorMod(System.identityHashCode(a), slots) != slot) {
                    continue
                }

                val map = Long2IntOpenHashMap()
                light(level, a, map, prior)
                if (old == null || old != map) {
                    contributions[a] = map
                    dirty = true
                }
            }
            active[level] = list
        }

        val gone = contributions.keys.iterator()
        while (gone.hasNext()) {
            if (gone.next() !in activeSet) {
                gone.remove()
                dirty = true
            }
        }

        if (!dirty) return

        val next = IdentityHashMap<Level, Long2IntOpenHashMap>()
        for ((level, list) in active) {
            var merged: Long2IntOpenHashMap? = null
            for (a in list) {
                val c = contributions[a] ?: continue
                if (c.isEmpty()) continue
                val m = merged ?: Long2IntOpenHashMap().also { merged = it }
                val it = c.long2IntEntrySet().fastIterator()
                while (it.hasNext()) {
                    val e = it.next()
                    m.put(e.longKey, brighter(m.get(e.longKey), e.intValue))
                }
            }
            merged?.let { next[level] = it }
        }

        publish(mc, next, levels)
    }

    private fun brighter(a: Int, b: Int): Int =
        max(a and 0xF, b and 0xF) or (max((a shr 4) and 0xF, (b shr 4) and 0xF) shl 4)

    private fun publish(mc: Minecraft, next: Map<Level, Long2IntOpenHashMap>, levels: Collection<Level>) {
        val previous = snapshot
        snapshot = next
        if (debug) {
            for ([level, map] in next) {
                var maxB = 0
                var maxS = 0

                val iterator = map.values.iterator()

                while (iterator.hasNext()) {
                    val v = iterator.nextInt()
                    maxB = max(maxB, v and 0xF)
                    maxS = max(maxS, (v shr 4) and 0xF)
                }

                LOGGER.info(
                    "[portal-light] {}: {} cells, brightest block {} sky {}",
                    level.dimension().location(), map.size, maxB, maxS
                )
            }
            LOGGER.info("[portal-light] lookups with portal light since last change: {}, lookups from an unknown level view: {}", hits, unknownLevel)
            hits = 0
            unknownLevel = 0
        }
        for (level in levels) {
            if (level is ClientLevel) markChanged(mc, level, previous[level], next[level])
        }
    }

    private fun partner(level: ClientLevel, a: PortalControllerBlockEntity): Pair<PortalControllerBlockEntity, Level>? {
        val bPos = a.linkedPos ?: return null
        val dim = a.linkedDim?.takeIf { it != level.dimension() }
        val bLevel: Level = if (dim != null) ClientDimensions.get(dim)?.level ?: return null else level
        @Suppress("DEPRECATION")
        if (!bLevel.hasChunkAt(bPos)) return null
        val b = bLevel.getBlockEntity(bPos) as? PortalControllerBlockEntity ?: return null
        if (b.linkedPos != a.blockPos) return null
        return b to bLevel
    }

    private fun light(
        level: ClientLevel, a: PortalControllerBlockEntity, out: Long2IntOpenHashMap,
        prior: Map<Level, Long2IntOpenHashMap>,
    ) {
        val (b, dest) = partner(level, a) ?: return
        val t = a.transformTo(b) ?: return
        val entry = PortalFluids.Opening.of(a)
        val exit = PortalFluids.Opening.of(b)
        val axis = entry.axis
        val plane = a.portalPlane.center.get(axis)
        val lateral = Direction.Axis.entries.filter { it != axis }
        val ua = lateral[0]
        val va = lateral[1]

        val box = entry.box
        val i0 = Mth.floor(box.min(ua) - 0.5) + 1
        val i1 = Mth.ceil(box.max(ua) - 0.5) - 1
        val j0 = Mth.floor(box.min(va) - 0.5) + 1
        val j1 = Mth.ceil(box.max(va) - 0.5) - 1
        if (i1 < i0 || j1 < j0) return
        if ((i1 - i0 + 1).toLong() * (j1 - j0 + 1) > maxOpeningCells) return

        val exitLateral = Direction.Axis.entries.filter { it != exit.axis }

        for (positive in booleanArrayOf(true, false)) {
            if (!entry.opensFrom(positive)) continue
            val along = if (positive) entry.boundary else entry.boundary - 1
            val inward = Direction.fromAxisAndDirection(
                axis, if (positive) Direction.AxisDirection.NEGATIVE else Direction.AxisDirection.POSITIVE
            )
            val blockSeeds = Long2IntOpenHashMap()
            val skySeeds = Long2IntOpenHashMap()
            for (i in i0..i1) for (j in j0..j1) {
                val f = cell(axis, along, ua, i, va, j)
                val d = mapCell(t, plane, exit, f, inward) ?: continue
                @Suppress("DEPRECATION")
                if (!dest.hasChunkAt(d)) continue
                val (bl, sl) = exitLight(dest, d, exitLateral, prior[dest])
                if (bl > 1) blockSeeds.put(f.asLong(), bl)
                if (sl > 1) skySeeds.put(f.asLong(), sl)
            }
            if (!blockSeeds.isEmpty()) flood(level, blockSeeds, 0, entry, along, positive, out)
            if (!skySeeds.isEmpty()) flood(level, skySeeds, 4, entry, along, positive, out)
        }
    }

    private val probe = BlockPos.MutableBlockPos()

    private fun exitLight(
        dest: Level, d: BlockPos, lateral: List<Direction.Axis>, prior: Long2IntOpenHashMap?,
    ): Pair<Int, Int> {
        fun block(p: BlockPos): Int {
            val v = dest.getBrightness(LightLayer.BLOCK, p)
            return if (prior == null) v else max(v, prior.get(p.asLong()) and 0xF)
        }
        fun sky(p: BlockPos): Int {
            val v = dest.getBrightness(LightLayer.SKY, p)
            return if (prior == null) v else max(v, (prior.get(p.asLong()) shr 4) and 0xF)
        }
        var bl = block(d)
        var sl = sky(d)
        val ua = Direction.fromAxisAndDirection(lateral[0], Direction.AxisDirection.POSITIVE)
        val va = Direction.fromAxisAndDirection(lateral[1], Direction.AxisDirection.POSITIVE)
        for (du in -1..1) for (dv in -1..1) {
            if (du == 0 && dv == 0) continue
            val cost = (if (du != 0) 1 else 0) + (if (dv != 0) 1 else 0)
            probe.set(d).move(ua, du).move(va, dv)
            @Suppress("DEPRECATION")
            if (!dest.hasChunkAt(probe)) continue
            bl = max(bl, block(probe) - cost)
            sl = max(sl, sky(probe) - cost)
        }
        return bl to sl
    }

    private fun cell(axis: Direction.Axis, along: Int, ua: Direction.Axis, i: Int, va: Direction.Axis, j: Int): BlockPos {
        val c = IntArray(3)
        c[axis.ordinal] = along
        c[ua.ordinal] = i
        c[va.ordinal] = j
        return BlockPos(c[0], c[1], c[2])
    }

    private fun mapCell(t: PortalTransform, plane: Double, exit: PortalFluids.Opening, f: BlockPos, inward: Direction): BlockPos? {
        val axis = inward.axis
        val onPlane = Vec3(
            if (axis == Direction.Axis.X) plane else f.x + 0.5,
            if (axis == Direction.Axis.Y) plane else f.y + 0.5,
            if (axis == Direction.Axis.Z) plane else f.z + 0.5,
        )
        val mapped = t.point(onPlane)
        val outDir = t.direction(inward)
        if (outDir.axis != exit.axis) return null
        val along = if (outDir.axisDirection == Direction.AxisDirection.POSITIVE) exit.boundary else exit.boundary - 1
        return BlockPos(
            if (exit.axis == Direction.Axis.X) along else Mth.floor(mapped.x),
            if (exit.axis == Direction.Axis.Y) along else Mth.floor(mapped.y),
            if (exit.axis == Direction.Axis.Z) along else Mth.floor(mapped.z),
        )
    }

    private val scratch = BlockPos.MutableBlockPos()

    private fun dampening(level: Level, pos: Long): Int {
        scratch.set(pos)
        return max(1, level.getBlockState(scratch).getLightBlock(level, scratch))
    }

    private fun flood(
        level: Level, seeds: Long2IntOpenHashMap, shift: Int, entry: PortalFluids.Opening, along: Int, positive: Boolean,
        out: Long2IntOpenHashMap,
    ) {
        val layer = if (shift == 0) LightLayer.BLOCK else LightLayer.SKY
        fun vanilla(p: Long): Int {
            scratch.set(p)
            return level.getBrightness(layer, scratch)
        }

        val best = Long2IntOpenHashMap()
        val queue = LongArrayFIFOQueue()
        val it = seeds.long2IntEntrySet().fastIterator()
        while (it.hasNext()) {
            val e = it.next()
            val v = e.intValue - dampening(level, e.longKey)
            if (v <= vanilla(e.longKey)) continue
            if (v > best.get(e.longKey)) {
                best.put(e.longKey, v)
                queue.enqueue(e.longKey)
            }
        }

        while (!queue.isEmpty) {
            val p = queue.dequeueLong()
            val v = best.get(p)
            if (v <= 1) continue
            for (d in Direction.entries) {
                val n = BlockPos.offset(p, d)
                val back = crossesOpening(entry, p, n, along, positive)
                scratch.set(n)
                @Suppress("DEPRECATION")
                if (!level.hasChunkAt(scratch)) continue
                val nv = if (back) v else v - dampening(level, n)
                if (nv <= 0 || nv <= best.get(n)) continue
                if (nv <= vanilla(n)) continue
                best.put(n, nv)
                if (!back) queue.enqueue(n)
            }
        }

        val mask = (0xF shl shift).inv()
        val bi = best.long2IntEntrySet().fastIterator()
        while (bi.hasNext()) {
            val e = bi.next()
            val v = e.intValue
            if (v <= 0) continue
            val cur = out.get(e.longKey)
            if (v > (cur shr shift) and 0xF) out.put(e.longKey, (cur and mask) or (v shl shift))
        }
    }

    private fun crossesOpening(entry: PortalFluids.Opening, p: Long, n: Long, along: Int, positive: Boolean): Boolean {
        fun coord(k: Long) = when (entry.axis) {
            Direction.Axis.X -> BlockPos.getX(k)
            Direction.Axis.Y -> BlockPos.getY(k)
            Direction.Axis.Z -> BlockPos.getZ(k)
        }
        val from = coord(p)
        val to = coord(n)
        val crosses = if (positive) along in (to + 1)..from else along in from..<to
        if (!crosses) return false
        return entry.lateral(BlockPos.getX(n) + 0.5, BlockPos.getY(n) + 0.5, BlockPos.getZ(n) + 0.5)
    }

    private fun markChanged(mc: Minecraft, level: ClientLevel, old: Long2IntOpenHashMap?, new: Long2IntOpenHashMap?) {
        if (old == null && new == null) return
        val sections = LongOpenHashSet()
        fun touch(k: Long) {
            val x = BlockPos.getX(k)
            val y = BlockPos.getY(k)
            val z = BlockPos.getZ(k)
            for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
                sections.add(SectionPos.asLong((x + dx) shr 4, (y + dy) shr 4, (z + dz) shr 4))
            }
        }
        old?.long2IntEntrySet()?.forEach { if ((new?.get(it.longKey) ?: 0) != it.intValue) touch(it.longKey) }
        new?.long2IntEntrySet()?.forEach { if ((old?.get(it.longKey) ?: 0) != it.intValue) touch(it.longKey) }
        if (sections.isEmpty()) return

        val renderer = rendererFor(mc, level) ?: return
        val si = sections.iterator()
        while (si.hasNext()) {
            val s = si.nextLong()
            renderer.setSectionDirty(SectionPos.x(s), SectionPos.y(s), SectionPos.z(s))
        }
    }

    private fun rendererFor(mc: Minecraft, level: ClientLevel): LevelRenderer? {
        if (level === mc.level) return mc.levelRenderer
        return ClientDimensions.all.firstOrNull { it.level === level }?.renderer
    }
}