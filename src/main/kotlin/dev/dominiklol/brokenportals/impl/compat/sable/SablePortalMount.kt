package dev.dominiklol.brokenportals.impl.compat.sable

import dev.dominiklol.brokenportals.api.PortalFrame
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.companion.SableCompanion
import net.minecraft.world.level.ChunkPos
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.sublevel.ClientSubLevel
import dev.ryanhcode.sable.sublevel.SubLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import org.joml.Matrix3d
import org.joml.Vector3d

internal data class MountFrame(val center: Vec3, val axes: PortalFrame) {
    fun world(offset: Vec3): Vec3 = center.add(axes.vector(offset))
    fun offset(world: Vec3): Vec3 = axes.inverse(world.subtract(center))

    fun compose(local: PortalFrame?): PortalFrame = if (local == null) axes else
        PortalFrame(axes.vector(local.x), axes.vector(local.y), axes.vector(local.z))

    fun matrix() = Matrix3d(
        axes.x.x, axes.x.y, axes.x.z,
        axes.y.x, axes.y.y, axes.y.z,
        axes.z.x, axes.z.y, axes.z.z,
    )
}

internal data class SablePortalMount(
    val pose: MountFrame,
    val current: MountFrame,
    val previous: MountFrame,
) {
    // Logical displacement in blocks/tick, including the angular component at the crossing.
    fun velocityAt(world: Vec3): Vec3 {
        val offset = pose.offset(world)
        return current.world(offset).subtract(previous.world(offset))
    }

    companion object {
        private val loaded by lazy { PlatformUtil.isModLoaded("sable") }

        fun isPlot(level: Level, chunk: ChunkPos): Boolean = loaded && Impl.isPlot(level, chunk)

        fun canHold(level: Level, pos: BlockPos): Boolean =
            !SableCompanion.INSTANCE.isInPlotGrid(level, pos) || SableCompanion.INSTANCE.getContaining(level, pos) != null

        fun sample(level: Level, pos: BlockPos): SablePortalMount? =
            if (loaded) Impl.sample(level, pos) else null
    }

    private object Impl {
        fun isPlot(level: Level, chunk: ChunkPos): Boolean =
            SubLevelContainer.getContainer(level)?.inBounds(chunk) == true

        fun sample(level: Level, pos: BlockPos): SablePortalMount? {
            val ship = SableCompanion.INSTANCE.getContaining(level, pos) as? SubLevel ?: return null
            if (ship.isRemoved) return null
            val pivot = pos.center
            val current = frame(Pose3d(ship.logicalPose()), pivot)
            val previous = frame(Pose3d(ship.lastPose()), pivot)
            val pose = if (level.isClientSide) Client.frameFor(ship, pivot) ?: current else current
            return SablePortalMount(pose, current, previous)
        }

        private object Client {
            fun frameFor(ship: SubLevel, pivot: Vec3): MountFrame? =
                (ship as? ClientSubLevel)?.let { frame(Pose3d(it.renderPose()), pivot) }
        }

        private fun frame(pose: Pose3d, pivot: Vec3): MountFrame {
            fun axis(x: Double, y: Double, z: Double): Vec3 {
                val v = pose.orientation().transform(Vector3d(x, y, z))
                return Vec3(v.x, v.y, v.z)
            }
            return MountFrame(pose.transformPosition(pivot), PortalFrame(
                axis(1.0, 0.0, 0.0), axis(0.0, 1.0, 0.0), axis(0.0, 0.0, 1.0),
            ))
        }
    }
}
