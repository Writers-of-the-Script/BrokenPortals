package dev.dominiklol.brokenportals.impl.network.builder

import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderServer
import io.wispforest.endec.Endec
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext

class ActionBuilderModePacket : EndecPacket<ActionBuilderModePacket, String>(Endec.STRING) {
    override val id: ResourceLocation = PortalsMod.id("action_builder_mode")

    override fun handle(data: String, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            ActionBuilderServer.chooseMode(player, data)
        }
    }
}
