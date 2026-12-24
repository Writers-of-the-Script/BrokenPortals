package dev.dominiklol.brokenportals.impl.network

import net.minecraft.client.player.LocalPlayer
import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.data.PortalReject
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import dev.dominiklol.brokenportals.impl.PortalsMod

class PortalRejectPacket : EndecPacket<PortalRejectPacket, PortalReject>(PortalReject.ENDEC) {
    override fun handle(data: PortalReject, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? LocalPlayer ?: return@enqueueWork
            PortalTeleport.clientRejected(player, data)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_reject")
}