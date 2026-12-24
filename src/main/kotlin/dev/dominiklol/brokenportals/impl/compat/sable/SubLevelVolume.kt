package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.companion.math.Pose3dc
import dev.ryanhcode.sable.sublevel.ServerSubLevel
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3
import java.util.*
import kotlin.math.abs

internal object SubLevelVolume {
    private const val REBUILD_TICKS = 40L

    private class Entry(val blocks: IntArray, val bounds: IntArray, val builtAt: Long, var seenAt: Long)

    private val cache = HashMap<UUID, Entry>()

    fun blocks(sub: ServerSubLevel, now: Long): IntArray {
        val b = sub.plot.boundingBox
        val bounds = intArrayOf(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ())
        val cached = cache[sub.uniqueId]
        if (cached != null && cached.bounds.contentEquals(bounds) && now - cached.builtAt < REBUILD_TICKS) {
            cached.seenAt = now
            return cached.blocks
        }
        val level = sub.level as ServerLevel
        val out = IntArrayList()
        val pos = BlockPos.MutableBlockPos()
        for (x in bounds[0]..bounds[3]) for (y in bounds[1]..bounds[4]) for (z in bounds[2]..bounds[5]) {
            pos.set(x, y, z)
            if (!level.getBlockState(pos).isAir) out.add(x, y, z)
        }
        val blocks = out.toArray()
        cache[sub.uniqueId] = Entry(blocks, bounds, now, now)
        return blocks
    }

    fun forget(id: UUID) {
        cache.remove(id)
    }

    fun prune(now: Long) {
        if (cache.size > 16) cache.values.removeIf { now - it.seenAt > 200 }
    }

    fun clear() = cache.clear()

    class Frame(pose: Pose3dc) {
        private val ox: Double; private val oy: Double; private val oz: Double
        private val xx: Double; private val xy: Double; private val xz: Double
        private val yx: Double; private val yy: Double; private val yz: Double
        private val zx: Double; private val zy: Double; private val zz: Double

        init {
            val o = pose.transformPosition(Vec3.ZERO)
            val x = pose.transformPosition(Vec3(1.0, 0.0, 0.0)).subtract(o)
            val y = pose.transformPosition(Vec3(0.0, 1.0, 0.0)).subtract(o)
            val z = pose.transformPosition(Vec3(0.0, 0.0, 1.0)).subtract(o)
            ox = o.x; oy = o.y; oz = o.z
            xx = x.x; xy = x.y; xz = x.z
            yx = y.x; yy = y.y; yz = y.z
            zx = z.x; zy = z.y; zz = z.z
        }

        fun cx(bx: Int, by: Int, bz: Int) = ox + xx * (bx + 0.5) + yx * (by + 0.5) + zx * (bz + 0.5)
        fun cy(bx: Int, by: Int, bz: Int) = oy + xy * (bx + 0.5) + yy * (by + 0.5) + zy * (bz + 0.5)
        fun cz(bx: Int, by: Int, bz: Int) = oz + xz * (bx + 0.5) + yz * (by + 0.5) + zz * (bz + 0.5)

        fun support(dx: Double, dy: Double, dz: Double) =
            (abs(xx * dx + xy * dy + xz * dz) + abs(yx * dx + yy * dy + yz * dz) + abs(zx * dx + zy * dy + zz * dz)) * 0.5
    }

    fun range(blocks: IntArray, f: Frame, p: Vec3, n: Vec3): DoubleArray {
        var min = Double.POSITIVE_INFINITY
        var max = Double.NEGATIVE_INFINITY
        val s = f.support(n.x, n.y, n.z)
        var i = 0
        while (i < blocks.size) {
            val bx = blocks[i]; val by = blocks[i + 1]; val bz = blocks[i + 2]
            val d = (f.cx(bx, by, bz) - p.x) * n.x + (f.cy(bx, by, bz) - p.y) * n.y + (f.cz(bx, by, bz) - p.z) * n.z
            if (d - s < min) min = d - s
            if (d + s > max) max = d + s
            i += 3
        }
        return doubleArrayOf(min, max)
    }

    fun touchesAperture(
        blocks: IntArray, f: Frame, p: Vec3, n: Vec3, w: Vec3, hw: Double, h: Vec3, hh: Double, margin: Double, band: Double,
    ): Boolean {
        val sn = f.support(n.x, n.y, n.z)
        val sw = f.support(w.x, w.y, w.z)
        val sh = f.support(h.x, h.y, h.z)
        var i = 0
        while (i < blocks.size) {
            val bx = blocks[i]; val by = blocks[i + 1]; val bz = blocks[i + 2]
            val rx = f.cx(bx, by, bz) - p.x; val ry = f.cy(bx, by, bz) - p.y; val rz = f.cz(bx, by, bz) - p.z
            i += 3
            if (abs(rx * n.x + ry * n.y + rz * n.z) > sn + band) continue
            if (abs(rx * w.x + ry * w.y + rz * w.z) > hw + sw + margin) continue
            if (abs(rx * h.x + ry * h.y + rz * h.z) > hh + sh + margin) continue
            return true
        }
        return false
    }

    fun fitsAperture(
        blocks: IntArray, f: Frame, p: Vec3, n: Vec3, w: Vec3, hw: Double, h: Vec3, hh: Double, tolerance: Double, band: Double,
    ): Boolean {
        val sn = f.support(n.x, n.y, n.z)
        val sw = f.support(w.x, w.y, w.z)
        val sh = f.support(h.x, h.y, h.z)
        var any = false
        var i = 0
        while (i < blocks.size) {
            val bx = blocks[i]; val by = blocks[i + 1]; val bz = blocks[i + 2]
            val rx = f.cx(bx, by, bz) - p.x; val ry = f.cy(bx, by, bz) - p.y; val rz = f.cz(bx, by, bz) - p.z
            i += 3
            if (abs(rx * n.x + ry * n.y + rz * n.z) > sn + band) continue
            if (abs(rx * w.x + ry * w.y + rz * w.z) + sw > hw + tolerance) return false
            if (abs(rx * h.x + ry * h.y + rz * h.z) + sh > hh + tolerance) return false
            any = true
        }
        return any
    }

    fun sweepFitsAperture(
        blocks: IntArray, a: Frame, b: Frame, p: Vec3, n: Vec3, w: Vec3, hw: Double, h: Vec3, hh: Double, tolerance: Double,
    ): Boolean {
        val sw = b.support(w.x, w.y, w.z)
        val sh = b.support(h.x, h.y, h.z)
        var any = false
        var i = 0
        while (i < blocks.size) {
            val bx = blocks[i]; val by = blocks[i + 1]; val bz = blocks[i + 2]
            i += 3
            val ax = a.cx(bx, by, bz) - p.x; val ay = a.cy(bx, by, bz) - p.y; val az = a.cz(bx, by, bz) - p.z
            val ex = b.cx(bx, by, bz) - p.x; val ey = b.cy(bx, by, bz) - p.y; val ez = b.cz(bx, by, bz) - p.z
            val da = ax * n.x + ay * n.y + az * n.z
            val de = ex * n.x + ey * n.y + ez * n.z
            if ((da >= 0.0) == (de >= 0.0)) continue
            val t = da / (da - de)
            val hx = ax + (ex - ax) * t; val hy = ay + (ey - ay) * t; val hz = az + (ez - az) * t
            if (abs(hx * w.x + hy * w.y + hz * w.z) + sw > hw + tolerance) return false
            if (abs(hx * h.x + hy * h.y + hz * h.z) + sh > hh + tolerance) return false
            any = true
        }
        return any
    }

    private class IntArrayList {
        private var data = IntArray(192)
        private var size = 0

        fun add(x: Int, y: Int, z: Int) {
            if (size + 3 > data.size) data = data.copyOf(data.size * 2)
            data[size++] = x; data[size++] = y; data[size++] = z
        }

        fun toArray(): IntArray = data.copyOf(size)
    }
}
