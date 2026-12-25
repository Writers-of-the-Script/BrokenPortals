package dev.dominiklol.brokenportals.api

import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

@JvmRecord
@Suppress("unused")
data class PortalShape(
    val width: Double,
    val height: Double,
    val offsetRight: Double = 0.0,
    val offsetUp: Double = 0.0,
    val offsetFront: Double = 0.0,
    val thickness: Double = 1.0,
    val infinite: Boolean = false,
) {
    init {
        require(width > 0.0 && height > 0.0) { "Portal width/height must be positive (got $width x $height)" }
        require(thickness >= 0.0) { "Portal thickness must be >= 0 (got $thickness)" }
    }

    fun sameSizeAs(other: PortalShape): Boolean {
        if (infinite != other.infinite) return false
        return infinite || (abs(width - other.width) < 1e-6 && abs(height - other.height) < 1e-6)
    }

    fun localBox(orientation: PortalOrientation): AABB = localBox(orientation, width, height)

    internal fun localBox(orientation: PortalOrientation, width: Double, height: Double): AABB {
        val m = orientation.matrix
        val center = Vec3(0.5, 0.5, 0.5).add(m.transform(Vec3(offsetRight, offsetUp, offsetFront)))

        val h = if (infinite) {
            m.transform(Vec3(INFINITE_HALF_EXTENT, INFINITE_HALF_EXTENT, thickness / 2))
        } else {
            m.transform(Vec3(width / 2, height / 2, thickness / 2))
        }

        val half = Vec3(abs(h.x), abs(h.y), abs(h.z))
        return AABB(center.subtract(half), center.add(half))
    }

    internal fun reanchored(orientation: PortalOrientation, from: BlockPos, to: BlockPos): PortalShape {
        val offset = orientation.matrix.transpose().transform(Vec3.atLowerCornerOf(from.subtract(to)))
        return copy(
            offsetRight = offsetRight + offset.x,
            offsetUp = offsetUp + offset.y,
            offsetFront = offsetFront + offset.z,
        )
    }

    fun save(): CompoundTag = CompoundTag().apply {
        putDouble("w", width)
        putDouble("h", height)
        if (offsetRight != 0.0) putDouble("r", offsetRight)
        if (offsetUp != 0.0) putDouble("u", offsetUp)
        if (offsetFront != 0.0) putDouble("f", offsetFront)
        if (thickness != 1.0) putDouble("t", thickness)
        if (infinite) putBoolean("inf", true)
    }

    companion object {
        const val INFINITE_HALF_EXTENT = 32_000_000.0

        @JvmStatic
        @JvmOverloads
        fun infinite(offsetFront: Double = 0.0, thickness: Double = 1.0) =
            PortalShape(1.0, 1.0, offsetFront = offsetFront, thickness = thickness, infinite = true)

        @JvmStatic
        @JvmOverloads
        fun centered(width: Double, height: Double, thickness: Double = 1.0) =
            PortalShape(width, height, thickness = thickness)

        @JvmStatic
        fun fromBottomLeft(width: Int, height: Int) = PortalShape(
            width.toDouble(), height.toDouble(),
            offsetRight = (width - 1) / 2.0,
            offsetUp = (height - 1) / 2.0,
        )

        @JvmStatic
        fun load(tag: CompoundTag): PortalShape? = runCatching {
            PortalShape(
                width = tag.getDouble("w"),
                height = tag.getDouble("h"),
                offsetRight = tag.getDouble("r"),
                offsetUp = tag.getDouble("u"),
                offsetFront = tag.getDouble("f"),
                thickness = if (tag.contains("t")) tag.getDouble("t") else 1.0,
                infinite = tag.getBoolean("inf"),
            )
        }.getOrNull()
    }
}
