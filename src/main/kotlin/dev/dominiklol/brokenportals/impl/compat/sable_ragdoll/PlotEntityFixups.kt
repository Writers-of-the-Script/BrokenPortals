package dev.dominiklol.brokenportals.impl.compat.sable_ragdoll

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType

object PlotEntityFixups {
    private val LOG = LoggerFactory.getLogger("Portal/PlotEntityFixups")

    private const val RAGDOLL_SEAT = "dev.leo.sableplayerragdoll.entity.RagdollSeatEntity"

    private class RagdollSeat(val setPlotAnchor: MethodHandle, val hideRider: MethodHandle?)

    private val ragdollSeats = HashMap<Class<*>, RagdollSeat?>()

    @JvmField
    var debug = false

    private fun ragdollSeat(e: Entity): RagdollSeat? {
        val cls = e.javaClass
        if (cls.name != RAGDOLL_SEAT) return null
        return ragdollSeats.getOrPut(cls) {
            try {
                val lookup = MethodHandles.publicLookup()
                RagdollSeat(
                    lookup.findVirtual(cls, "setPlotAnchor", MethodType.methodType(Void.TYPE, BlockPos::class.java)),
                    runCatching {
                        lookup.findVirtual(cls, "hideRider", MethodType.methodType(Void.TYPE, ServerPlayer::class.java))
                    }.getOrNull(),
                )
            } catch (t: Throwable) {
                LOG.warn("Sable Ragdolls' seat has changed; ragdoll seats won't be fixed up after crossing dimensions", t)
                null
            }
        }
    }

    @JvmStatic
    fun afterMove(moved: Entity, oldPos: Vec3) {
        val seat = ragdollSeat(moved) ?: return
        try {
            val anchor = BlockPos.containing(moved.x, moved.y + 1.0e-4, moved.z)
            seat.setPlotAnchor.invoke(moved, anchor)
            if (debug) LOG.info("[rider] ragdoll seat {} anchored at {} (was at {})", moved.uuid, anchor, oldPos)
        } catch (t: Throwable) {
            LOG.warn("Couldn't move the anchor of ragdoll seat {}", moved.uuid, t)
        }
    }

    @JvmStatic
    fun afterRemount(seat: Entity, player: ServerPlayer) {
        val h = ragdollSeat(seat)?.hideRider ?: return
        try {
            h.invoke(seat, player)
        } catch (t: Throwable) {
            LOG.warn("Couldn't hide the rider of ragdoll seat {}", seat.uuid, t)
        }
    }
}
