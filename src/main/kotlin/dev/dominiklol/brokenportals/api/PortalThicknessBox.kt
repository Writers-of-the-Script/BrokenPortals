package dev.dominiklol.brokenportals.api

import net.minecraft.nbt.CompoundTag
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

@JvmRecord
data class PortalThicknessBox @JvmOverloads constructor(
    val width: Double,
    val height: Double,
    val depth: Double,
    val offsetRight: Double = 0.0,
    val offsetUp: Double = 0.0,
    val offsetFront: Double = 0.0,
) {
    init {
        require(listOf(width, height, depth).all { it.isFinite() && it in MIN_SIZE..MAX_SIZE })
        require(listOf(offsetRight, offsetUp, offsetFront).all { it.isFinite() && abs(it) <= MAX_OFFSET })
    }

    fun worldBox(orientation: PortalOrientation, center: Vec3): AABB {
        val matrix = orientation.matrix

        val c = center.add(matrix.transform(Vec3(offsetRight, offsetUp, offsetFront)))
        val h = matrix.transform(Vec3(width / 2.0, height / 2.0, depth / 2.0))

        val half = Vec3(abs(h.x), abs(h.y), abs(h.z))

        return AABB(c.subtract(half), c.add(half))
    }

    fun save(): CompoundTag = CompoundTag().apply {
        putDouble("w", width)
        putDouble("h", height)
        putDouble("d", depth)
        putDouble("r", offsetRight)
        putDouble("u", offsetUp)
        putDouble("f", offsetFront)
    }

    companion object {
        const val MIN_SIZE = 1.0 / 16.0
        const val MAX_SIZE = 512.0
        const val MAX_OFFSET = 64.0

        @JvmStatic
        fun load(tag: CompoundTag): PortalThicknessBox? = runCatching {
            PortalThicknessBox(
                tag.getDouble("w"), tag.getDouble("h"), tag.getDouble("d"),
                tag.getDouble("r"), tag.getDouble("u"), tag.getDouble("f")
            )
        }.getOrNull()
    }
}
