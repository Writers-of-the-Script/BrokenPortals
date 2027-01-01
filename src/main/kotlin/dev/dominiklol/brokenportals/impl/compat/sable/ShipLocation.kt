package dev.dominiklol.brokenportals.impl.compat.sable

import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.ryanhcode.sable.api.SubLevelHelper
import dev.ryanhcode.sable.companion.SableCompanion
import dev.ryanhcode.sable.sublevel.ServerSubLevel
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.util.Mth
import net.minecraft.world.level.ChunkPos
import kotlin.math.max
import kotlin.math.min

internal data class ShipLocation(val controller: BlockPos, val x0: Int, val x1: Int, val z0: Int, val z1: Int) {
    inline fun forEachChunk(action: (ChunkPos) -> Unit) {
        for (x in x0..x1) for (z in z0..z1) action(ChunkPos(x, z))
    }

    fun write(tag: CompoundTag): CompoundTag = tag.apply {
        putLong("controller", controller.asLong())
        putIntArray("chunks", intArrayOf(x0, x1, z0, z1))
    }

    companion object {
        private const val MARGIN = 8.0
        private const val MAX_CHUNKS = 16

        fun read(tag: CompoundTag): ShipLocation? {
            val chunks = tag.getIntArray("chunks")
            if (chunks.size != 4) return null
            return ShipLocation(BlockPos.of(tag.getLong("controller")), chunks[0], chunks[1], chunks[2], chunks[3])
        }

        fun of(portal: PortalControllerBlockEntity): ShipLocation? = Impl.of(portal)

        fun around(controller: BlockPos, minX: Double, maxX: Double, minZ: Double, maxZ: Double): ShipLocation {
            val cx = controller.x shr 4
            val cz = controller.z shr 4

            return ShipLocation(
                controller,
                max(Mth.floor(minX - MARGIN) shr 4, cx - MAX_CHUNKS), min(Mth.floor(maxX + MARGIN) shr 4, cx + MAX_CHUNKS),
                max(Mth.floor(minZ - MARGIN) shr 4, cz - MAX_CHUNKS), min(Mth.floor(maxZ + MARGIN) shr 4, cz + MAX_CHUNKS),
            )
        }
    }

    private object Impl {
        @Suppress("UnstableApiUsage")
        fun of(portal: PortalControllerBlockEntity): ShipLocation? {
            val level = portal.level ?: return null
            val ship = SableCompanion.INSTANCE.getContaining(level, portal.blockPos) as? ServerSubLevel ?: return null

            var minX = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE

            var minZ = Double.MAX_VALUE
            var maxZ = -Double.MAX_VALUE

            for (part in SubLevelHelper.getLoadingDependencyChain(ship)) {
                val box = part.boundingBox()
                minX = min(minX, box.minX())
                maxX = max(maxX, box.maxX())
                minZ = min(minZ, box.minZ())
                maxZ = max(maxZ, box.maxZ())
            }

            return around(BlockPos.containing(portal.controllerCenter), minX, maxX, minZ, maxZ)
        }
    }
}
