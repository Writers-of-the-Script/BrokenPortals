package dev.dominiklol.brokenportals.impl.network.crossdim

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.crossdim.DimClosePayload

class DimClosePacket : EndecPacket<DimClosePacket, DimClosePayload>(DimClosePayload.ENDEC) {
    override fun handle(data: DimClosePayload, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { ClientDimensions.close(data.dim) }
    }

    override val id: ResourceLocation = PortalsMod.id("dim_close")
}