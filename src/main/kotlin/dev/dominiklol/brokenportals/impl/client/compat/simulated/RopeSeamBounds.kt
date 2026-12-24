package dev.dominiklol.brokenportals.impl.client.compat.simulated

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity
import dev.simulated_team.simulated.content.blocks.rope.RopeStrandHolderBehavior
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.server.PortalTeleport

object RopeSeamBounds {
    private val present: Boolean by lazy { PlatformUtil.isModLoaded("simulated") }

    @JvmStatic
    fun extend(be: BlockEntity, box: AABB): AABB = if (present) Impl.extend(be, box) else box

    @JvmStatic
    fun of(be: BlockEntity): AABB? = if (present) Impl.of(be) else null

    private object Impl {
        private fun holder(be: BlockEntity) =
            (be as? SmartBlockEntity)
                ?.getBehaviour(RopeStrandHolderBehavior.TYPE)
                ?.takeIf { it.ownsRope() }

        fun of(be: BlockEntity): AABB? {
            val strand = holder(be)?.clientStrand ?: return null
            return extend(be, strand.bounds.inflate(1.0))
        }

        fun extend(be: BlockEntity, box: AABB): AABB {
            val level = be.level as? ClientLevel ?: return box
            val strand = holder(be)?.clientStrand ?: return box
            val portals = ClientPortalRegistry.snapshot(level)
            if (portals.isEmpty()) return box
            val pts = strand.points.map { p -> p.position().let { Vec3(it.x, it.y, it.z) } }
            if (pts.size < 2) return box

            var out = box
            for (a in portals) {
                if (a.isRemoved || a.isCrossDimension || a.exitOnly) continue
                val plane = a.portalPlane
                if ((1 until pts.size).none { plane.crosses(pts[it - 1], pts[it]) }) continue
                val (_, t) = PortalTeleport.pair(level, a) ?: continue
                for (p in pts) {
                    val q = t.point(p)
                    out = out.minmax(AABB(q, q).inflate(0.5))
                }
            }
            return out
        }
    }
}
