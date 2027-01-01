package dev.dominiklol.brokenportals.impl.network

import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.gun.PortalGun
import dev.dominiklol.brokenportals.impl.gun.PortalGunFire

class PortalGunFirePacket : EndecPacket<PortalGunFirePacket, PortalGunFire>(PortalGunFire.ENDEC) {
    override fun handle(data: PortalGunFire, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            if (data.color == PortalGunFire.RESET) PortalGun.reset(player) else PortalGun.fire(player, data.color)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_gun_fire")
}