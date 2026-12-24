package dev.dominiklol.brokenportals.api

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel

data class PortalPlacement(
    val level: ServerLevel,
    val pos: BlockPos,
    val front: Direction,
    val top: Direction = defaultTop(front),
    val mirrored: Boolean = false,
    val shape: PortalShape? = PortalShape.centered(1.0, 1.0),
    val side: PortalSide = PortalSide.BOTH,
    val roll: Float = 0f,
    val replace: Boolean = false,
) {
    val orientation: PortalOrientation get() = PortalOrientation(front, top, mirrored)

    companion object {
        @JvmStatic
        @JvmOverloads
        fun vertical(
            level: ServerLevel,
            pos: BlockPos,
            facing: Direction,
            shape: PortalShape? = PortalShape.centered(1.0, 1.0),
            mirrored: Boolean = false,
            side: PortalSide = PortalSide.BOTH,
            roll: Float = 0f,
        ): PortalPlacement {
            require(facing.axis.isHorizontal) { "Vertical portal must face a horizontal direction, got $facing" }
            return PortalPlacement(level, pos, facing, Direction.UP, mirrored, shape, side, roll)
        }

        @JvmStatic
        @JvmOverloads
        fun horizontal(
            level: ServerLevel,
            pos: BlockPos,
            facing: Direction = Direction.UP,
            top: Direction = Direction.NORTH,
            shape: PortalShape? = PortalShape.centered(1.0, 1.0),
            mirrored: Boolean = false,
            side: PortalSide = PortalSide.BOTH,
            roll: Float = 0f,
        ): PortalPlacement {
            require(facing.axis == Direction.Axis.Y) { "Horizontal portal must face UP or DOWN, got $facing" }
            require(top.axis.isHorizontal) { "Horizontal portal's top must be horizontal, got $top" }
            return PortalPlacement(level, pos, facing, top, mirrored, shape, side, roll)
        }

        @JvmStatic
        fun defaultTop(front: Direction): Direction =
            if (front.axis == Direction.Axis.Y) Direction.NORTH else Direction.UP
    }
}