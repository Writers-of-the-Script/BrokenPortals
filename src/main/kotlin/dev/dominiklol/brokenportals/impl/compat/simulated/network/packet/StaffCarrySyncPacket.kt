package dev.dominiklol.brokenportals.impl.compat.simulated.network.packet

import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.compat.simulated.StaffPortalClient
import dev.dominiklol.brokenportals.impl.compat.simulated.network.StaffCarrySync

class StaffCarrySyncPacket : EndecPacket<StaffCarrySyncPacket, StaffCarrySync>(StaffCarrySync.ENDEC) {
    override fun handle(data: StaffCarrySync, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { StaffPortalClient.onCarrySync(data) }
    }

    override val id: ResourceLocation = PortalsMod.id("staff_carry_sync")
}
