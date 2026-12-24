package dev.dominiklol.brokenportals.impl.compat.sable.network.packet.crossdim

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.compat.sable.CrossDimSableClient
import dev.dominiklol.brokenportals.impl.compat.sable.network.crossdim.DimSablePayload

class DimSablePacket : EndecPacket<DimSablePacket, DimSablePayload>(DimSablePayload.ENDEC) {
    override fun handle(data: DimSablePayload, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { CrossDimSableClient.onPayload(data) }
    }

    override val id: ResourceLocation = PortalsMod.id("dim_sable")
}