package dev.dominiklol.brokenportals.impl.network.interact

import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.interact.PortalAction
import dev.dominiklol.brokenportals.impl.interact.PortalInteractServer
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext

class PortalActionPacket : EndecPacket<PortalActionPacket, PortalAction>(PortalAction.ENDEC) {
    override fun handle(data: PortalAction, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            PortalInteractServer.handle(player, data)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_action")
}