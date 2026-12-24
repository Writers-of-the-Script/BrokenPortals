package dev.dominiklol.brokenportals.api.math

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.Vec3i
import net.minecraft.world.phys.Vec3

class Mat3i private constructor(private val m: IntArray) {
    operator fun get(row: Int, col: Int) = m[col * 3 + row]

    fun transform(x: Int, y: Int, z: Int) = BlockPos(
        get(0, 0) * x + get(0, 1) * y + get(0, 2) * z,
        get(1, 0) * x + get(1, 1) * y + get(1, 2) * z,
        get(2, 0) * x + get(2, 1) * y + get(2, 2) * z
    )

    fun transform(v: Vec3) = Vec3(
        get(0, 0) * v.x + get(0, 1) * v.y + get(0, 2) * v.z,
        get(1, 0) * v.x + get(1, 1) * v.y + get(1, 2) * v.z,
        get(2, 0) * v.x + get(2, 1) * v.y + get(2, 2) * v.z
    )

    fun transform(d: Direction): Direction {
        val v = transform(d.stepX, d.stepY, d.stepZ)
        return Direction.getNearest(v.x.toFloat(), v.y.toFloat(), v.z.toFloat())
    }

    fun transpose() = Mat3i(IntArray(9) { i -> get(i / 3, i % 3) })

    fun mul(o: Mat3i) = Mat3i(IntArray(9) { i ->
        val row = i % 3
        val col = i / 3
        get(row, 0) * o[0, col] + get(row, 1) * o[1, col] + get(row, 2) * o[2, col]
    })

    val determinant: Int
        get() = get(0, 0) * (get(1, 1) * get(2, 2) - get(1, 2) * get(2, 1)) -
            get(0, 1) * (get(1, 0) * get(2, 2) - get(1, 2) * get(2, 0)) +
            get(0, 2) * (get(1, 0) * get(2, 1) - get(1, 1) * get(2, 0))

    companion object {
        fun columns(c0: Vec3i, c1: Vec3i, c2: Vec3i) =
            Mat3i(intArrayOf(c0.x, c0.y, c0.z, c1.x, c1.y, c1.z, c2.x, c2.y, c2.z))
    }
}