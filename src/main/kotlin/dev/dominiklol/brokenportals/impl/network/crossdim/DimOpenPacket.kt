package dev.dominiklol.brokenportals.impl.network.crossdim

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.crossdim.DimOpenPayload

class DimOpenPacket : EndecPacket<DimOpenPacket, DimOpenPayload>(DimOpenPayload.ENDEC) {
    override fun handle(data: DimOpenPayload, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { ClientDimensions.open(data) }
    }

    override val id: ResourceLocation = PortalsMod.id("dim_open")
}