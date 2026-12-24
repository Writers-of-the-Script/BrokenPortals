package dev.dominiklol.brokenportals.impl.compat.sable.network.packet.crossdim

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelStraddleClient
import dev.dominiklol.brokenportals.impl.compat.sable.network.crossdim.DimStraddleSync

class DimStraddleSyncPacket : EndecPacket<DimStraddleSyncPacket, DimStraddleSync>(DimStraddleSync.ENDEC) {
    override fun handle(data: DimStraddleSync, cx: PacketHandlerContext) {
        if (cx.isServerbound) return

        cx.enqueueWork {
            SubLevelStraddleClient.onRemoteSync(data)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("dim_straddle_sync")
}