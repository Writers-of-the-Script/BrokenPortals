package dev.dominiklol.brokenportals.impl.client.renderer

import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/** A tree over cached entrance bounds. Entrances that need live bounds are supplied separately. */
internal class PortalPairIndex(pairs: List<PortalJobCollector.PairInfo>) {
    private class Entry(val pair: PortalJobCollector.PairInfo, val bounds: AABB) {
        val x = (bounds.minX + bounds.maxX) * 0.5
        val y = (bounds.minY + bounds.maxY) * 0.5
        val z = (bounds.minZ + bounds.maxZ) * 0.5
    }

    private class Node(
        val bounds: AABB,
        val from: Int,
        val until: Int,
        val left: Node? = null,
        val right: Node? = null,
    )

    private val entries = pairs.map { Entry(it, it.cullBox) }.toTypedArray()
    private val root = if (entries.isEmpty()) null else build(0, entries.size)

    private fun build(from: Int, until: Int): Node {
        var bounds = entries[from].bounds
        var minX = entries[from].x
        var minY = entries[from].y
        var minZ = entries[from].z
        var maxX = minX
        var maxY = minY
        var maxZ = minZ
        for (i in from + 1 until until) {
            val entry = entries[i]
            bounds = bounds.minmax(entry.bounds)
            minX = minOf(minX, entry.x)
            minY = minOf(minY, entry.y)
            minZ = minOf(minZ, entry.z)
            maxX = maxOf(maxX, entry.x)
            maxY = maxOf(maxY, entry.y)
            maxZ = maxOf(maxZ, entry.z)
        }
        if (until - from <= 8) return Node(bounds, from, until)
        val x = maxX - minX
        val y = maxY - minY
        val z = maxZ - minZ
        val order = when {
            x >= y && x >= z -> byX
            y >= z -> byY
            else -> byZ
        }
        java.util.Arrays.sort(entries, from, until, order)
        val mid = (from + until) ushr 1
        return Node(bounds, from, until, build(from, mid), build(mid, until))
    }

    fun query(
        frustum: Frustum,
        eye: Vec3,
        mainEye: Vec3?,
        rangeSq: Double,
        unindexed: Set<PortalJobCollector.PairInfo>,
    ): List<PortalJobCollector.PairInfo> {
        val result = ArrayList<PortalJobCollector.PairInfo>()
        fun visit(node: Node) {
            if (node.bounds.distanceToSqr(eye) > rangeSq &&
                (mainEye == null || node.bounds.distanceToSqr(mainEye) > rangeSq)) return
            if (!frustum.isVisible(node.bounds)) return
            val left = node.left
            if (left != null) {
                visit(left)
                visit(checkNotNull(node.right))
            } else {
                for (i in node.from until node.until) {
                    val pair = entries[i].pair
                    if (!pair.retired && pair !in unindexed) result.add(pair)
                }
            }
        }
        root?.let(::visit)
        result.addAll(unindexed)
        return result
    }

    private companion object {
        val byX = Comparator<Entry> { a, b -> a.x.compareTo(b.x) }
        val byY = Comparator<Entry> { a, b -> a.y.compareTo(b.y) }
        val byZ = Comparator<Entry> { a, b -> a.z.compareTo(b.z) }
    }
}
