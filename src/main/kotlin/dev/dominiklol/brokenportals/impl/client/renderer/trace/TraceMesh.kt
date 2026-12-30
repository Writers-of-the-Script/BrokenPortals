package dev.dominiklol.brokenportals.impl.client.renderer.trace

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal class TraceRegion(
    val x: Int, val y: Int, val z: Int,
    val sizeX: Int, val sizeY: Int, val sizeZ: Int,
) {
    val volume = sizeX * sizeY * sizeZ
    val state = ByteArray(volume)

    fun index(lx: Int, ly: Int, lz: Int) = lx + sizeX * (lz + sizeZ * ly)

    fun contains(lx: Int, ly: Int, lz: Int) = lx in 0 until sizeX && ly in 0 until sizeY && lz in 0 until sizeZ

    fun depthOf(px: Double, py: Double, pz: Double): Double = min(
        min(min(px - x, x + sizeX - px), min(py - y, y + sizeY - py)), min(pz - z, z + sizeZ - pz)
    )

    fun touchesSection(sx: Int, sy: Int, sz: Int): Boolean {
        val bx = sx shl 4
        val by = sy shl 4
        val bz = sz shl 4
        return bx < x + sizeX && bx + 16 > x && by < y + sizeY && by + 16 > y && bz < z + sizeZ && bz + 16 > z
    }

    companion object {
        const val UNSEEN: Byte = 0
        const val QUEUED: Byte = 1
        const val OPEN: Byte = 2
        const val SOLID: Byte = 3
    }
}

internal class TraceMesh(val regions: List<TraceRegion>) {
    private var quads = FloatArray(FLOATS * 1024)
    private var cells = IntArray(CELL_INTS * 1024)
    var size = 0
        private set

    fun add(region: Int, cx: Int, cy: Int, cz: Int, v: FloatArray, kind: Int) {
        if (isParallelogram(v)) {
            put(region, cx, cy, cz, v, 0, 1, 3, 2, kind)
        } else {
            put(region, cx, cy, cz, v, 0, 1, 2, 2, kind or TRIANGLE)
            put(region, cx, cy, cz, v, 0, 2, 3, 3, kind or TRIANGLE)
        }
    }

    private fun put(region: Int, cx: Int, cy: Int, cz: Int, v: FloatArray, @Suppress("SameParameterValue") a: Int, b: Int, d: Int, c: Int, kind: Int) {
        if ((size + 1) * FLOATS > quads.size) quads = quads.copyOf(quads.size * 2)
        if ((size + 1) * CELL_INTS > cells.size) cells = cells.copyOf(cells.size * 2)
        if (!write(quads, size * FLOATS, v, a, b, d, c, kind)) return

        val r = regions[region]
        val w = size * CELL_INTS
        cells[w] = region
        fun range(slot: Int, axis: Int, owner: Int, limit: Int) {
            var lo = Float.MAX_VALUE
            var hi = -Float.MAX_VALUE

            for (k in intArrayOf(a, b, c, d)) {
                lo = min(lo, v[k * STRIDE + axis]); hi = max(hi, v[k * STRIDE + axis])
            }

            var from = floor(lo + CELL_EPS).toInt()
            var to = floor(hi - CELL_EPS).toInt()
            if (from > to) { from = owner; to = owner }
            cells[w + slot] = from.coerceIn(0, limit - 1)
            cells[w + slot + 1] = to.coerceIn(0, limit - 1)
        }
        range(1, 0, cx, r.sizeX)
        range(3, 1, cy, r.sizeY)
        range(5, 2, cz, r.sizeZ)
        size++
    }

    class Packed(val cells: IntArray, val quads: FloatArray, val bases: IntArray, val quadCount: Int)

    fun pack(): Packed {
        val bases = IntArray(regions.size)
        var total = 0
        for ([i, r] in regions.withIndex()) { bases[i] = total; total += r.volume }

        val counts = IntArray(total)
        eachCell { _, cell -> if (counts[cell] < MAX_PER_CELL) counts[cell]++ }

        val starts = IntArray(total)
        var stored = 0
        for (i in 0 until total) { starts[i] = stored; stored += counts[i] }

        check(stored < 1 shl 24) { "too many faces" }

        val out = FloatArray(stored * FLOATS)
        val filled = IntArray(total)

        eachCell { quad, cell ->
            if (filled[cell] < counts[cell]) {
                System.arraycopy(quads, quad * FLOATS, out, (starts[cell] + filled[cell]++) * FLOATS, FLOATS)
            }
        }

        val packed = IntArray(total)

        for ([i, r] in regions.withIndex()) {
            val free = freeDistance(r, counts, bases[i])

            for (c in 0 until r.volume) {
                val at = bases[i] + c
                packed[at] = if (counts[at] > 0) counts[at] or (starts[at] shl 8) else free[c].toInt() shl 8
            }
        }

        return Packed(packed, out, bases, stored)
    }

    private inline fun eachCell(use: (quad: Int, cell: Int) -> Unit) {
        val bases = IntArray(regions.size)
        for (i in 1 until regions.size) bases[i] = bases[i - 1] + regions[i - 1].volume
        for (quad in 0 until size) {
            val w = quad * CELL_INTS
            val r = regions[cells[w]]
            for (y in cells[w + 3]..cells[w + 4]) for (z in cells[w + 5]..cells[w + 6]) for (x in cells[w + 1]..cells[w + 2]) {
                use(quad, bases[cells[w]] + r.index(x, y, z))
            }
        }
    }

    private fun freeDistance(r: TraceRegion, counts: IntArray, base: Int): ByteArray {
        val far = 127
        val d = ByteArray(r.volume) {
            if (counts[base + it] > 0 || r.state[it] != TraceRegion.OPEN) 0 else far.toByte()
        }

        fun sweep(dir: Int) {
            val ys = if (dir > 0) 0 until r.sizeY else r.sizeY - 1 downTo 0
            for (y in ys) {
                val zs = if (dir > 0) 0 until r.sizeZ else r.sizeZ - 1 downTo 0
                for (z in zs) {
                    val xs = if (dir > 0) 0 until r.sizeX else r.sizeX - 1 downTo 0
                    for (x in xs) {
                        val i = r.index(x, y, z)
                        var best = d[i].toInt()
                        if (best <= 1) continue
                        val py = y - dir
                        if (py in 0 until r.sizeY) for (dz in -1..1) for (dx in -1..1) {
                            val nx = x + dx
                            val nz = z + dz
                            if (nx in 0 until r.sizeX && nz in 0 until r.sizeZ) best = min(best, d[r.index(nx, py, nz)] + 1)
                        }
                        val pz = z - dir
                        if (pz in 0 until r.sizeZ) for (dx in -1..1) {
                            val nx = x + dx
                            if (nx in 0 until r.sizeX) best = min(best, d[r.index(nx, y, pz)] + 1)
                        }
                        val px = x - dir
                        if (px in 0 until r.sizeX) best = min(best, d[r.index(px, y, z)] + 1)
                        d[i] = best.toByte()
                    }
                }
            }
        }
        sweep(1)
        sweep(-1)
        return d
    }

    companion object {
        const val STRIDE = 7
        const val TEXELS = 6
        const val FLOATS = TEXELS * 4

        const val SOLID = 0
        const val CUTOUT = 1
        const val CUTOUT_MIPPED = 2
        const val TRANSLUCENT = 3
        const val TRIANGLE = 4

        // Only for objects. Their opacity follows from ALPHA_SHIFT on, in 8 bits.
        const val NO_CULL = 8
        const val BLOCK_ATLAS = 16
        const val ALPHA_SHIFT = 5

        private const val CELL_INTS = 7
        private const val MAX_PER_CELL = 255
        private const val CELL_EPS = 1e-3f

        /** Writes one face, false if it has no area. */
        fun write(q: FloatArray, at: Int, v: FloatArray, a: Int, b: Int, d: Int, c: Int, kind: Int): Boolean {
            val pa = a * STRIDE
            val pb = b * STRIDE
            val pc = c * STRIDE
            val pd = d * STRIDE
            val e1x = v[pb] - v[pa]
            val e1y = v[pb + 1] - v[pa + 1]
            val e1z = v[pb + 2] - v[pa + 2]
            val e2x = v[pd] - v[pa]
            val e2y = v[pd + 1] - v[pa + 1]
            val e2z = v[pd + 2] - v[pa + 2]
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            if (nx * nx + ny * ny + nz * nz < 1e-12f) return false

            var o = at
            q[o++] = v[pa]; q[o++] = v[pa + 1]; q[o++] = v[pa + 2]; q[o++] = v[pa + 3]
            q[o++] = e1x; q[o++] = e1y; q[o++] = e1z; q[o++] = v[pa + 4]
            q[o++] = e2x; q[o++] = e2y; q[o++] = e2z; q[o++] = kind.toFloat()
            q[o++] = v[pb + 3] - v[pa + 3]; q[o++] = v[pb + 4] - v[pa + 4]
            q[o++] = v[pd + 3] - v[pa + 3]; q[o++] = v[pd + 4] - v[pa + 4]
            q[o++] = v[pa + 5]; q[o++] = v[pb + 5]; q[o++] = v[pd + 5]; q[o++] = v[pc + 5]
            q[o++] = v[pa + 6]; q[o++] = v[pb + 6]; q[o++] = v[pd + 6]; q[o] = v[pc + 6]
            return true
        }

        fun isParallelogram(v: FloatArray): Boolean {
            for (k in 0 until 3) if (abs(v[k] + v[2 * STRIDE + k] - v[STRIDE + k] - v[3 * STRIDE + k]) > 1e-4f) return false
            for (k in 3 until 5) if (abs(v[k] + v[2 * STRIDE + k] - v[STRIDE + k] - v[3 * STRIDE + k]) > 1e-5f) return false
            return true
        }
    }
}
