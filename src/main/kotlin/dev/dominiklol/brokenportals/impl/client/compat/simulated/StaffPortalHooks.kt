package dev.dominiklol.brokenportals.impl.client.compat.simulated

import dev.simulated_team.simulated.SimulatedClient
import net.minecraft.client.player.LocalPlayer
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelStraddle

object StaffPortalHooks {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") && PlatformUtil.isModLoaded("simulated") }

    @JvmStatic
    fun onLocalTeleport(player: LocalPlayer, t: PortalTransform) {
        if (loaded) Impl.onLocalTeleport(player, t)
    }

    private object Impl {
        fun onLocalTeleport(player: LocalPlayer, t: PortalTransform) {
            val held = SimulatedClient.PHYSICS_STAFF_CLIENT_HANDLER.dragSession?.dragOrientation()
            StaffPortalClient.onLocalTeleport(
                player.uuid,
                SubLevelStraddle.Mapping.of(t),
                held,
            )
        }
    }
}
