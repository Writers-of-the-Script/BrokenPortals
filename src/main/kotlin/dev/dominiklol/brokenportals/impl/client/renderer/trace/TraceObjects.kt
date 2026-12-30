package dev.dominiklol.brokenportals.impl.client.renderer.trace

import kotlin.math.max
import kotlin.math.min

internal class ObjectMesh {
    var quads = FloatArray(TraceMesh.FLOATS * 64)
        private set
    var textures = IntArray(64)
        private set
    var size = 0
        private set

    var clusters = FloatArray(0)
        private set
    val low = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
    val high = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)

    fun add(v: FloatArray, kind: Int, texture: Int) {
        if (TraceMesh.isParallelogram(v)) {
            put(v, 0, 1, 3, 2, kind, texture)
        } else {
            put(v, 0, 1, 2, 2, kind or TraceMesh.TRIANGLE, texture)
            put(v, 0, 2, 3, 3, kind or TraceMesh.TRIANGLE, texture)
        }
    }

    private fun put(v: FloatArray, @Suppress("SameParameterValue") a: Int, b: Int, d: Int, c: Int, kind: Int, texture: Int) {
        if ((size + 1) * TraceMesh.FLOATS > quads.size) quads = quads.copyOf(quads.size * 2)
        if (size == textures.size) textures = textures.copyOf(size * 2)
        if (!TraceMesh.write(quads, size * TraceMesh.FLOATS, v, a, b, d, c, kind)) return
        textures[size++] = texture
    }

    fun finish(): ObjectMesh {
        val count = (size + CLUSTER - 1) / CLUSTER
        clusters = FloatArray(count * 8)
        for (n in 0 until count) {
            val first = n * CLUSTER
            val last = min(size, first + CLUSTER)
            val o = n * 8
            for (k in 0 until 3) {
                var lo = Float.MAX_VALUE
                var hi = -Float.MAX_VALUE
                for (q in first until last) {
                    val at = q * TraceMesh.FLOATS + k
                    val p = quads[at]
                    val e1 = quads[at + 4]
                    val e2 = quads[at + 8]
                    lo = min(lo, p + min(e1, 0f) + min(e2, 0f))
                    hi = max(hi, p + max(e1, 0f) + max(e2, 0f))
                }
                clusters[o + k] = lo - PAD
                clusters[o + 4 + k] = hi + PAD
                low[k] = min(low[k], lo - PAD)
                high[k] = max(high[k], hi + PAD)
            }
            clusters[o + 3] = first.toFloat()
            clusters[o + 7] = (last - first).toFloat()
        }
        return this
    }

    companion object {
        const val CLUSTER = 24
        private const val PAD = 2e-3f
    }
}

internal class ObjectInstance(val x: Double, val y: Double, val z: Double, val mesh: ObjectMesh, val self: Boolean) {
    fun touches(r: TraceRegion) =
        x + mesh.high[0] > r.x && x + mesh.low[0] < r.x + r.sizeX &&
            y + mesh.high[1] > r.y && y + mesh.low[1] < r.y + r.sizeY &&
            z + mesh.high[2] > r.z && z + mesh.low[2] < r.z + r.sizeZ
}

internal class TextureSlot(val scaleU: Float, val scaleV: Float, val offsetU: Float, val offsetV: Float)

internal class TraceObjects(val data: FloatArray, val quads: FloatArray, val ranges: IntArray) {
    companion object {

        fun pack(
            regions: List<TraceRegion>, instances: List<ObjectInstance>, maxQuads: Int, slot: (Int) -> TextureSlot?,
        ): TraceObjects {
            val firstQuad = HashMap<ObjectMesh, Int>()
            var quadCount = 0
            val shown = instances.filter { i ->
                if (i.mesh.size == 0) return@filter false
                if (i.mesh !in firstQuad) {
                    if (quadCount + i.mesh.size > maxQuads) return@filter false
                    firstQuad[i.mesh] = quadCount
                    quadCount += i.mesh.size
                }
                true
            }

            val quads = FloatArray(max(1, quadCount) * TraceMesh.FLOATS)

            for ([mesh, first] in firstQuad) {
                System.arraycopy(mesh.quads, 0, quads, first * TraceMesh.FLOATS, mesh.size * TraceMesh.FLOATS)
                for (q in 0 until mesh.size) {
                    val o = (first + q) * TraceMesh.FLOATS
                    val s = slot(mesh.textures[q])
                    if (s == null) {
                        quads[o + 11] = (quads[o + 11].toInt() or TraceMesh.BLOCK_ATLAS).toFloat()
                    } else if (s === MISSING) {
                        for (k in 4 until 7) quads[o + k] = 0f
                        for (k in 8 until 11) quads[o + k] = 0f
                    } else {
                        quads[o + 3] = quads[o + 3] * s.scaleU + s.offsetU
                        quads[o + 7] = quads[o + 7] * s.scaleV + s.offsetV
                        quads[o + 12] *= s.scaleU
                        quads[o + 13] *= s.scaleV
                        quads[o + 14] *= s.scaleU
                        quads[o + 15] *= s.scaleV
                    }
                }
            }

            val out = Floats()
            val clusterAt = HashMap<ObjectMesh, Int>()

            for ([mesh, first] in firstQuad) {
                clusterAt[mesh] = out.size / 4
                for (n in 0 until mesh.clusters.size / 8) for (k in 0 until 8) {
                    out += mesh.clusters[n * 8 + k] + if (k == 3) first.toFloat() else 0f
                }
            }

            val ranges = IntArray(regions.size * 4)

            for ([ri, r] in regions.withIndex()) {
                val here = shown.filter { it.touches(r) }

                val entries = here.map { i ->
                    val at = out.size / 4

                    val ox = (i.x - r.x).toFloat()
                    val oy = (i.y - r.y).toFloat()
                    val oz = (i.z - r.z).toFloat()

                    out += ox; out += oy; out += oz; out += clusterAt.getValue(i.mesh).toFloat()
                    out += (i.mesh.clusters.size / 8).toFloat(); out += 0f; out += 0f; out += 0f

                    Entry(
                        floatArrayOf(ox + i.mesh.low[0], oy + i.mesh.low[1], oz + i.mesh.low[2]),
                        floatArrayOf(ox + i.mesh.high[0], oy + i.mesh.high[1], oz + i.mesh.high[2]), at, i.self,
                    )
                }

                ranges[ri * 4] = out.size / 4
                tree(out, entries.filter { it.self })
                ranges[ri * 4 + 1] = out.size / 4
                tree(out, entries.filterNot { it.self })
                ranges[ri * 4 + 2] = out.size / 4
            }
            if (out.size == 0) repeat(4) { out += 0f }
            return TraceObjects(out.toArray(), quads, ranges)
        }

        private class Entry(val low: FloatArray, val high: FloatArray, val instance: Int, val self: Boolean)

        private fun tree(out: Floats, entries: List<Entry>) {
            if (entries.isEmpty()) return

            val low = FloatArray(3) { k -> entries.minOf { it.low[k] } }
            val high = FloatArray(3) { k -> entries.maxOf { it.high[k] } }
            val node = out.size

            for (k in 0 until 3) out += low[k]

            out += 0f

            for (k in 0 until 3) out += high[k]

            out += if (entries.size == 1) entries[0].instance.toFloat() else -1f

            if (entries.size > 1) {
                val axis = (0 until 3).maxBy { high[it] - low[it] }
                val sorted = entries.sortedBy { it.low[axis] + it.high[axis] }
                tree(out, sorted.subList(0, sorted.size / 2))
                tree(out, sorted.subList(sorted.size / 2, sorted.size))
            }

            out[node + 3] = (out.size / 4).toFloat()
        }

        private class Floats {
            private var data = FloatArray(1024)
            var size = 0
                private set

            operator fun plusAssign(v: Float) {
                if (size == data.size) data = data.copyOf(size * 2)
                data[size++] = v
            }

            operator fun set(i: Int, v: Float) { data[i] = v }

            fun toArray() = data.copyOf(size)
        }

        val MISSING = TextureSlot(0f, 0f, 0f, 0f)
    }
}
