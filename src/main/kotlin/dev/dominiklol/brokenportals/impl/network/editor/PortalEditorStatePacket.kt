package dev.dominiklol.brokenportals.impl.network.editor

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.handling.PortalEditorClient
import dev.dominiklol.brokenportals.impl.editor.PortalEditorState

class PortalEditorStatePacket :
    EndecPacket<PortalEditorStatePacket, PortalEditorState>(PortalEditorState.ENDEC) {

    override fun handle(data: PortalEditorState, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { PortalEditorClient.receive(data) }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_editor_state")
}