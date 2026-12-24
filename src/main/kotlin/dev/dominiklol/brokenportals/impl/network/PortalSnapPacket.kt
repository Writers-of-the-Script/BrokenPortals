package dev.dominiklol.brokenportals.impl.network

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.data.PortalSnap
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.handling.PortalEntityCrossing

class PortalSnapPacket : EndecPacket<PortalSnapPacket, PortalSnap>(PortalSnap.ENDEC) {
    override fun handle(data: PortalSnap, cx: PacketHandlerContext) {
        if (cx.isServerbound) return

        cx.enqueueWork {
            val entity = cx.player?.level()?.getEntity(data.id) ?: return@enqueueWork
            if (entity.isControlledByLocalInstance) return@enqueueWork
            PortalEntityCrossing.onSnap(entity, data)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_snap")
}