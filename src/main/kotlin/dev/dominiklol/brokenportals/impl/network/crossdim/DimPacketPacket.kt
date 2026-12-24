package dev.dominiklol.brokenportals.impl.network.crossdim

import net.minecraft.client.Minecraft
import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.crossdim.DimPacketPayload

class DimPacketPacket : EndecPacket<DimPacketPacket, DimPacketPayload>(DimPacketPayload.ENDEC) {
    override fun handle(data: DimPacketPayload, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork {
            val conn = Minecraft.getInstance().connection ?: return@enqueueWork
            ClientDimensions.handle(data.dim, CrossDimPackets.unwrap(data.data, conn.registryAccess()))
        }
    }

    override val id: ResourceLocation = PortalsMod.id("dim_packet")
}