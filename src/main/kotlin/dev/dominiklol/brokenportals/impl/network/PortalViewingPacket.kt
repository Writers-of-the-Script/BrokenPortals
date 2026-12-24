package dev.dominiklol.brokenportals.impl.network

import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.data.PortalViewingList
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.viewing.PortalViewingServer

class PortalViewingPacket : EndecPacket<PortalViewingPacket, PortalViewingList>(PortalViewingList.ENDEC) {
    override fun handle(data: PortalViewingList, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            PortalViewingServer.report(player, data.portals)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_viewing")
}