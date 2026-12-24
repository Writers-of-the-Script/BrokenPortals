package dev.dominiklol.brokenportals.impl.network.action

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.action.ActionState
import dev.dominiklol.brokenportals.impl.client.handling.PortalActionClient

class ActionStatePacket : EndecPacket<ActionStatePacket, ActionState>(ActionState.ENDEC) {
    override fun handle(data: ActionState, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { PortalActionClient.receive(data) }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_action_state")
}
