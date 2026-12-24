package dev.dominiklol.brokenportals.impl.network.action

import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.action.ActionSoundPlayback
import dev.dominiklol.brokenportals.impl.client.handling.PortalActionSounds
import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext

class ActionSoundPacket : EndecPacket<ActionSoundPacket, ActionSoundPlayback>(ActionSoundPlayback.ENDEC) {
    override fun handle(data: ActionSoundPlayback, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { PortalActionSounds.play(data) }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_action_sound")
}
