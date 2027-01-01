package dev.dominiklol.brokenportals.impl.network.builder

import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.builder.PortalBuildRequest
import dev.dominiklol.brokenportals.impl.builder.PortalBuildServer
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext

class PortalBuildPacket : EndecPacket<PortalBuildPacket, PortalBuildRequest>(PortalBuildRequest.ENDEC) {
    override fun handle(data: PortalBuildRequest, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            PortalBuildServer.handle(player, data)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_build")
}
