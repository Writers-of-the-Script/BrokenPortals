package dev.dominiklol.brokenportals.impl.network.editor

import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.editor.PortalEditorServer
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.editor.PortalEditorApply

class PortalEditorApplyPacket :
    EndecPacket<PortalEditorApplyPacket, PortalEditorApply>(PortalEditorApply.ENDEC) {

    override fun handle(data: PortalEditorApply, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return
        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            PortalEditorServer.handleApply(player, BlockPos.of(data.pos), data.config)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_editor_apply")
}