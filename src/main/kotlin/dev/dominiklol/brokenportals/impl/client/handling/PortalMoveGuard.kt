package dev.dominiklol.brokenportals.impl.client.handling

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.impl.client.renderer.PortalExitSmoothing
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRoll
import dev.dominiklol.brokenportals.impl.compat.sable.SableMomentum
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.phys.Vec3

/** The server kicks players that send a position that isn't a number. */
object PortalMoveGuard {
    private val LOGGER = LogUtils.getLogger()

    private var lastGood: Vec3? = null
    private var lastPlayer = 0
    private var lastPortalTick = -1

    fun onPortal(player: LocalPlayer) {
        lastPortalTick = player.tickCount
    }

    @JvmStatic
    fun beforeSending(player: LocalPlayer) {
        val at = player.position()
        val motion = player.deltaMovement
        val id = System.identityHashCode(player)
        if (finite(at) && finite(motion)) {
            lastGood = at
            lastPlayer = id
            return
        }

        LOGGER.error(
            "[portal] Invalid player movement: position={} motion={} inherited={} yaw={} pitch={} onGround={} lastGood={} ticksSincePortal={}",
            at, motion, SableMomentum.describe(player), player.yRot, player.xRot, player.onGround(), lastGood,
            if (lastPortalTick < 0) "never" else player.tickCount - lastPortalTick
        )

        player.deltaMovement = Vec3.ZERO
        SableMomentum.clear(player)
        PortalRoll.reset()
        PortalExitSmoothing.reset()

        val back = lastGood?.takeIf { lastPlayer == id } ?: return
        if (finite(at)) return
        player.setPos(back.x, back.y, back.z)
        player.xo = back.x; player.yo = back.y; player.zo = back.z
        player.xOld = back.x; player.yOld = back.y; player.zOld = back.z
    }

    fun canTeleport(player: LocalPlayer, to: Vec3, t: PortalTransform): Boolean {
        if (finite(to)) return true
        LOGGER.error("[portal] Invalid portal exit: from={} to={} rotation={} origin={}", player.position(), to, t.rotationQuaternion(), t.point(Vec3.ZERO))
        return false
    }

    fun safeMotion(player: LocalPlayer, mapped: Vec3): Vec3 {
        if (finite(mapped)) return mapped
        LOGGER.error("[portal] Invalid portal exit speed: before={} after={}", player.deltaMovement, mapped)
        return Vec3.ZERO
    }

    private fun finite(v: Vec3) = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()
}
