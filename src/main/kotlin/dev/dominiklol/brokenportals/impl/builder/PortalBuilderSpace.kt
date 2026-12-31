package dev.dominiklol.brokenportals.impl.builder

import com.mojang.blaze3d.vertex.PoseStack
import dev.ryanhcode.sable.companion.ClientSubLevelAccess
import dev.ryanhcode.sable.companion.SableCompanion
import dev.ryanhcode.sable.companion.SubLevelAccess
import dev.ryanhcode.sable.companion.math.Pose3d
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Quaternionf
import kotlin.math.abs

internal class PortalBuilderSpace private constructor(private val pivot: Vec3, private val pose: Pose3d?) {
    fun point(world: Vec3): Vec3 = pose?.transformPositionInverse(world) ?: world
    fun vector(world: Vec3): Vec3 = pose?.transformNormalInverse(world) ?: world
    fun worldPoint(local: Vec3): Vec3 = pose?.transformPosition(local) ?: local

    fun horizontal(player: Player): Direction {
        if (pose == null) return player.direction
        val ahead = vector(Vec3.directionFromRotation(0f, player.yRot))
        val flat = if (abs(ahead.x) + abs(ahead.z) > 1.0e-3) ahead else vector(player.lookAngle)
        return Direction.getNearest(flat.x, 0.0, flat.z)
    }

    fun applyTo(poseStack: PoseStack, camera: Vec3) {
        val origin = (if (pose == null) pivot else worldPoint(pivot)).subtract(camera)
        poseStack.translate(origin.x, origin.y, origin.z)
        if (pose != null) poseStack.mulPose(Quaternionf(pose.orientation()))
    }

    fun relative(box: AABB): AABB = box.move(pivot.scale(-1.0))

    companion object {
        fun at(level: Level, pos: BlockPos): PortalBuilderSpace? {
            val pivot = Vec3.atLowerCornerOf(pos)

            val ship = ship(level, pos)
                ?: return if (SableCompanion.INSTANCE.isInPlotGrid(level, pos)) null else PortalBuilderSpace(pivot, null)

            val pose = if (level.isClientSide && ship is ClientSubLevelAccess) ship.renderPose() else ship.logicalPose()

            return PortalBuilderSpace(pivot, Pose3d(pose))
        }

        fun world(player: Player): PortalBuilderSpace =
            PortalBuilderSpace(Vec3.atLowerCornerOf(player.blockPosition()), null)

        fun ship(level: Level, pos: BlockPos): SubLevelAccess? = SableCompanion.INSTANCE.getContaining(level, pos)

        fun same(level: Level, a: BlockPos, b: BlockPos): Boolean = ship(level, a) === ship(level, b)

        fun attached(level: Level, pos: BlockPos, moved: BlockPos? = null): Boolean = ship(level, pos) == null ||
            BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1)).any {
                val steps = it.distManhattan(pos)
                steps in 1..2 && it != moved && !level.getBlockState(it).isAir
            }
    }
}
