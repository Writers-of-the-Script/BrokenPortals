package dev.dominiklol.brokenportals.impl.network.crossdim

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.crossdim.SeamlessDimSwitch
import dev.dominiklol.brokenportals.impl.crossdim.DimSwitched

class DimSwitchedPacket : EndecPacket<DimSwitchedPacket, DimSwitched>(DimSwitched.ENDEC) {
    override fun handle(data: DimSwitched, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { SeamlessDimSwitch.confirmed(data.dim) }
    }

    override val id: ResourceLocation = PortalsMod.id("dim_switched")
}
