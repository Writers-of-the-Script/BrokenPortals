package dev.dominiklol.brokenportals.impl.client.renderer

import dev.dominiklol.brokenportals.impl.client.terrain.PortalTerrain
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil

internal class PortalCoverage(val offsetX: Float, val offsetZ: Float, val missing: IntArray) {
    companion object {
        private const val HALF = PortalTerrain.RADIUS_BLOCKS / 16
        const val SIZE = HALF * 2 + 1

        fun capture(ctx: PortalRenderer.Ctx, eye: Vec3, planeY: Double, end: Float): PortalCoverage? {
            val y = Mth.floor(planeY + if (eye.y < planeY) 0.001 else -0.001)
            if (ctx.level.isOutsideBuildHeight(y)) return null

            val section = ctx.level.getSectionIndex(y)
            val originX = (Mth.floor(eye.x) shr 4) - HALF
            val originZ = (Mth.floor(eye.z) shr 4) - HALF
            val reach = ceil((end + 4f) / 16f).toInt().coerceAtMost(HALF)
            val indices = HALF - reach..HALF + reach

            val pos = BlockPos.MutableBlockPos()

            var missing: IntArray? = null

            for (z in indices) for (x in indices) {
                val cx = originX + x
                val cz = originZ + z

                val chunk = ctx.level.chunkSource.getChunk(cx, cz, false)

                if (chunk != null) {
                    if (chunk.getSection(section).hasOnlyAir()) continue
                    pos.set(cx shl 4, y, cz shl 4)
                    if (ctx.terrain.isSectionReady(ctx.lr, pos)) continue
                }

                if (missing == null) missing = IntArray(SIZE)
                missing[z] = missing[z] or (1 shl x)
            }

            return PortalCoverage(
                (eye.x - originX * 16).toFloat(), (eye.z - originZ * 16).toFloat(), missing ?: return null
            )
        }
    }
}
