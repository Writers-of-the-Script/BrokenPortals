package dev.dominiklol.brokenportals.impl.network.builder

import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderModeRequest
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderServer
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext

class PortalBuilderModePacket : EndecPacket<PortalBuilderModePacket, PortalBuilderModeRequest>(PortalBuilderModeRequest.ENDEC) {
    override fun handle(data: PortalBuilderModeRequest, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            PortalBuilderServer.chooseMode(player, data.mode)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_builder_mode")
}
