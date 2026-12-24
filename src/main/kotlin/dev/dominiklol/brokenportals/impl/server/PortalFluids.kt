package dev.dominiklol.brokenportals.impl.server

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.Mth
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import java.util.*

object PortalFluids {
    @JvmField
    var enabled = true

    class Link(@JvmField val level: Level, @JvmField val pos: BlockPos, @JvmField val dir: Direction)

    data class Opening(val axis: Direction.Axis, val boundary: Int, val box: AABB, val openPositive: Boolean, val openNegative: Boolean) {
        fun opensFrom(positive: Boolean) = if (positive) openPositive else openNegative

        fun lateral(x: Double, y: Double, z: Double): Boolean {
            for (a in Direction.Axis.entries) {
                if (a == axis) continue
                val v = when (a) { Direction.Axis.X -> x; Direction.Axis.Y -> y; Direction.Axis.Z -> z }
                if (v <= box.min(a) || v >= box.max(a)) return false
            }
            return true
        }

        companion object {
            @JvmStatic
            fun of(be: PortalControllerBlockEntity): Opening {
                val plane = be.portalPlane
                val c = plane.center.get(plane.axis)
                val step = be.planeForward.axisDirection.step
                val (pos, neg) = when (be.side) {
                    PortalSide.BOTH -> true to true
                    PortalSide.FRONT -> (step > 0) to (step < 0)
                    PortalSide.BACK -> (step < 0) to (step > 0)
                }
                return Opening(plane.axis, Mth.floor(c + 0.5), plane.box, pos, neg)
            }
        }
    }

    private class Face(val side: Opening, val enter: Boolean, val plane: Double, val dest: Level?, val t: PortalTransform?, val exit: Opening?)

    private class Cached(val time: Long, val faces: List<Face>)

    private val cache = WeakHashMap<Level, Cached>()

    private val through = ThreadLocal.withInitial { 0 }

    private fun faces(level: Level): List<Face> {
        if (!enabled || level !is ServerLevel) return emptyList()
        val time = level.gameTime
        cache[level]?.let { if (it.time == time) return it.faces }
        val list = build(level)
        cache[level] = Cached(time, list)
        return list
    }

    private fun build(level: ServerLevel): List<Face> {
        var out: MutableList<Face>? = null
        for (be in ServerPortalRegistry.of(level)) {
            if (be.isRemoved || be.linkedPos == null) continue
            val side = Opening.of(be)
            val plane = be.portalPlane.center.get(side.axis)
            val partner = be.partner(level.server)
            val t = partner?.let { be.transformTo(it) }
            val face = if (partner != null && t != null) {
                Face(side, !be.exitOnly, plane, partner.level, t, Opening.of(partner))
            } else {
                Face(side, !be.exitOnly, plane, null, null, null)
            }
            if (out == null) out = ArrayList(2)
            out += face
        }
        return out ?: emptyList()
    }

    private fun faceFrom(level: Level, pos: BlockPos, dir: Direction): Face? {
        val list = faces(level)
        if (list.isEmpty()) return null
        val axis = dir.axis
        val positiveStep = dir.axisDirection == Direction.AxisDirection.POSITIVE
        val faceCoord = pos.get(axis) + if (positiveStep) 1 else 0
        val x = pos.x + 0.5
        val y = pos.y + 0.5
        val z = pos.z + 0.5
        for (f in list) {
            val s = f.side
            if (s.axis != axis || s.boundary != faceCoord) continue
            if (!s.lateral(x, y, z)) continue
            if (s.opensFrom(!positiveStep)) return f
        }
        return null
    }

    @JvmStatic
    fun leadsIn(openings: List<Opening>, pos: BlockPos, dir: Direction): Boolean {
        val axis = dir.axis
        val positiveStep = dir.axisDirection == Direction.AxisDirection.POSITIVE
        val faceCoord = pos.get(axis) + if (positiveStep) 1 else 0
        for (s in openings) {
            if (s.axis != axis || s.boundary != faceCoord) continue
            if (!s.lateral(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)) continue
            if (s.opensFrom(!positiveStep)) return true
        }
        return false
    }

    @JvmStatic
    fun isPortalFace(level: Level, pos: BlockPos, dir: Direction): Boolean =
        faceFrom(level, pos, dir) != null || faceFrom(level, pos.relative(dir), dir.opposite) != null

    @JvmStatic
    fun spreadAcross(level: Level, pos: BlockPos, dir: Direction): Link? {
        val f = faceFrom(level, pos, dir) ?: return null
        return if (f.enter) map(f, pos, dir) else null
    }

    @JvmStatic
    fun across(level: Level, pos: BlockPos, dir: Direction): Link? {
        val f = faceFrom(level, pos, dir) ?: return null
        return map(f, pos, dir)
    }

    private fun map(f: Face, pos: BlockPos, dir: Direction): Link? {
        val dest = f.dest ?: return null
        val t = f.t ?: return null
        val exit = f.exit ?: return null

        val axis = dir.axis
        val onPlane = Vec3(
            if (axis == Direction.Axis.X) f.plane else pos.x + 0.5,
            if (axis == Direction.Axis.Y) f.plane else pos.y + 0.5,
            if (axis == Direction.Axis.Z) f.plane else pos.z + 0.5,
        )
        val mapped = t.point(onPlane)
        val outDir = t.direction(dir)
        if (outDir.axis != exit.axis) return null
        val outPositive = outDir.axisDirection == Direction.AxisDirection.POSITIVE
        if (!exit.opensFrom(outPositive)) return null
        if (!exit.lateral(mapped.x, mapped.y, mapped.z)) return null

        val along = if (outPositive) exit.boundary else exit.boundary - 1
        val out = BlockPos(
            if (exit.axis == Direction.Axis.X) along else Mth.floor(mapped.x),
            if (exit.axis == Direction.Axis.Y) along else Mth.floor(mapped.y),
            if (exit.axis == Direction.Axis.Z) along else Mth.floor(mapped.z),
        )
        return Link(dest, out, outDir)
    }

    @JvmStatic
    fun neighborState(level: Level, pos: BlockPos, at: BlockPos): BlockState? {
        if (faces(level).isEmpty()) return null
        val dir = Direction.fromDelta(at.x - pos.x, at.y - pos.y, at.z - pos.z) ?: return null
        if (faceFrom(level, pos, dir) != null) {
            val link = across(level, pos, dir) ?: return AIR
            if (link.dir == Direction.DOWN) return AIR
            return if (link.level.isLoaded(link.pos)) link.level.getBlockState(link.pos) else AIR
        }
        if (faceFrom(level, at, dir.opposite) != null) return AIR
        return null
    }

    @JvmStatic
    fun sourceNeighbors(level: Level, pos: BlockPos, fluid: Fluid): Int {
        var n = 0
        for (d in Direction.Plane.HORIZONTAL) {
            val at = pos.relative(d)
            val state = neighborState(level, pos, at) ?: level.getBlockState(at)
            val fs = state.fluidState
            if (fs.isSource && fs.type.isSame(fluid)) n++
        }
        return n
    }

    @JvmStatic
    fun notifyAcross(level: Level, pos: BlockPos) {
        if (faces(level).isEmpty()) return
        for (d in Direction.entries) {
            val link = across(level, pos, d) ?: continue
            val dl = link.level
            if (!dl.isLoaded(link.pos)) continue
            val fs = dl.getFluidState(link.pos)
            if (!fs.isEmpty) dl.scheduleTick(link.pos, fs.type, fs.type.getTickDelay(dl))
        }
    }

    @JvmStatic
    fun isThrough(): Boolean = through.get() > 0

    @JvmStatic
    fun beginThrough() = through.set(through.get() + 1)

    @JvmStatic
    fun endThrough() = through.set(through.get() - 1)

    private val AIR: BlockState = Blocks.AIR.defaultBlockState()
}