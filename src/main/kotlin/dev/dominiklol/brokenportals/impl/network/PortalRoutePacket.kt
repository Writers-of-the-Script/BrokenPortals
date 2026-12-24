package dev.dominiklol.brokenportals.impl.network

import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.routing.PortalRouteUpdate
import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext

class PortalRoutePacket : EndecPacket<PortalRoutePacket, PortalRouteUpdate>(PortalRouteUpdate.ENDEC) {
    override val id: ResourceLocation = PortalsMod.id("portal_route")

    override fun handle(data: PortalRouteUpdate, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { PortalRouteClient.update(data) }
    }
}
