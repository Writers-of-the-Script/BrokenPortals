package dev.dominiklol.brokenportals.impl.compat.sable.network.packet

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelStraddleClient
import dev.dominiklol.brokenportals.impl.compat.sable.network.SubLevelStraddleSync

class SubLevelStraddleSyncPacket : EndecPacket<SubLevelStraddleSyncPacket, SubLevelStraddleSync>(SubLevelStraddleSync.ENDEC) {
    override fun handle(data: SubLevelStraddleSync, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { SubLevelStraddleClient.onSync(data) }
    }

    override val id: ResourceLocation = PortalsMod.id("sublevel_straddle_sync")
}
