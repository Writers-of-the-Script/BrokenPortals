package dev.dominiklol.brokenportals.impl.compat.simulated.network.packet

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.compat.simulated.RopeSeamClient
import dev.dominiklol.brokenportals.impl.compat.simulated.network.RopeRemapSync

class RopeRemapSyncPacket : EndecPacket<RopeRemapSyncPacket, RopeRemapSync>(RopeRemapSync.ENDEC) {
    override fun handle(data: RopeRemapSync, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { RopeSeamClient.onRemap(data) }
    }

    override val id: ResourceLocation = PortalsMod.id("rope_remap_sync")
}
