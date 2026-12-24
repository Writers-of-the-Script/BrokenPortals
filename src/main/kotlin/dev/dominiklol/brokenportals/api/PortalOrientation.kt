package dev.dominiklol.brokenportals.api

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.Vec3i
import net.minecraft.world.level.block.state.BlockState
import dev.dominiklol.brokenportals.api.math.Mat3i
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlock

@JvmRecord
data class PortalOrientation(val front: Direction, val top: Direction, val mirrored: Boolean) {
    val isValid: Boolean get() = front.axis != top.axis

    val right: Vec3i
        get() = top.normal.cross(front.normal).let { if (mirrored) it.multiply(-1) else it }

    val matrix: Mat3i get() = Mat3i.columns(right, top.normal, front.normal)

    fun toWorld(local: Vec3i): BlockPos = matrix.transform(local.x, local.y, local.z)
    fun toCanonical(world: Vec3i): BlockPos = matrix.transpose().transform(world.x, world.y, world.z)

    companion object {
        val CANONICAL = PortalOrientation(Direction.SOUTH, Direction.UP, false)

        fun of(state: BlockState): PortalOrientation {
            if (!state.hasProperty(PortalControllerBlock.FRONT)) return CANONICAL
            val o = PortalOrientation(
                state.getValue(PortalControllerBlock.FRONT),
                state.getValue(PortalControllerBlock.TOP),
                state.getValue(PortalControllerBlock.MIRRORED)
            )
            return if (o.isValid) o else CANONICAL
        }
    }
}