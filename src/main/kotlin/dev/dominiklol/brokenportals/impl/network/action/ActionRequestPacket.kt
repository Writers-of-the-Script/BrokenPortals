package dev.dominiklol.brokenportals.impl.network.action

import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.action.ActionRequest
import dev.dominiklol.brokenportals.impl.action.PortalActionServer

class ActionRequestPacket : EndecPacket<ActionRequestPacket, ActionRequest>(ActionRequest.ENDEC) {
    override fun handle(data: ActionRequest, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            PortalActionServer.handleRequest(player, BlockPos.of(data.pos))
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_action_request")
}