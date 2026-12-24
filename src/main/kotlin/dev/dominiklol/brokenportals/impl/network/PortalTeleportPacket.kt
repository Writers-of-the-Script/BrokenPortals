package dev.dominiklol.brokenportals.impl.network

import io.wispforest.endec.Endec
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import dev.dominiklol.brokenportals.impl.PortalsMod

class PortalTeleportPacket : EndecPacket<PortalTeleportPacket, BlockPos>(BLOCK_POS) {
    override fun handle(data: BlockPos, cx: PacketHandlerContext) {
        if (!cx.isServerbound) return

        cx.enqueueWork {
            val player = cx.player as? ServerPlayer ?: return@enqueueWork
            PortalTeleport.handleRequest(player, data)
        }
    }

    override val id: ResourceLocation = PortalsMod.id("portal_teleport")

    companion object {
        private val BLOCK_POS: Endec<BlockPos> = Endec.LONG.xmap({ BlockPos.of(it) }, { it.asLong() })
    }
}