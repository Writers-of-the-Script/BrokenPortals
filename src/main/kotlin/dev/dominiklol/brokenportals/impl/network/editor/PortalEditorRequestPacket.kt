package dev.dominiklol.brokenportals.impl.network.editor

import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.editor.PortalEditorServer
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.editor.PortalEditorRequest

class PortalEditorRequestPacket :
    EndecPacket<PortalEditorRequestPacket, PortalEditorRequest>(PortalEditorRequest.ENDEC) {

    override fun handle(data: PortalEditorRequest, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            PortalEditorServer.handleRequest(player, BlockPos.of(data.pos))
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_editor_request")
}