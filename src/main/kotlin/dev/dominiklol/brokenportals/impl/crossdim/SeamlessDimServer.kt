package dev.dominiklol.brokenportals.impl.crossdim

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.advancements.CriteriaTriggers
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ChunkPos
import net.thebrokenscript.brokencore.api.network.PacketSender
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import dev.dominiklol.brokenportals.impl.compat.sable.CrossDimShipMirror
import dev.dominiklol.brokenportals.impl.far.FarChunkSender
import dev.dominiklol.brokenportals.impl.mixin.features.portal.EntityInvoker
import dev.dominiklol.brokenportals.impl.registry.BPPackets

object SeamlessDimServer {
    private var switching: ServerPlayer? = null
    private val kept = LongOpenHashSet()

    @JvmStatic
    fun keepChunk(player: ServerPlayer, pos: ChunkPos): Boolean {
        if (player !== switching) return false
        kept.add(pos.toLong())
        return true
    }

    fun switch(player: ServerPlayer, from: ServerLevel, dest: ServerLevel, r: PortalTeleport.Result) {
        val server = player.server
        val farOld = FarChunkSender.sentIn(player, from)

        kept.clear()
        switching = player
        try {
            from.removePlayerImmediately(player, Entity.RemovalReason.CHANGED_DIMENSION)
        } finally {
            switching = null
        }
        (player as EntityInvoker).`bp$unsetRemoved`()

        PacketSender.sendToPlayer(player, BPPackets.DIM_SWITCHED_PACKET.of(DimSwitched(dest.dimension())))

        player.setServerLevel(dest)
        player.moveTo(r.pos.x, r.pos.y, r.pos.z, r.yaw, r.pitch)
        player.yHeadRot = r.yaw
        player.deltaMovement = r.motion
        player.fallDistance = 0f
        player.connection.resetPosition()
        dest.addDuringTeleport(player)
        CrossDimShipMirror.onSwitched(player, from, dest)

        player.connection.send(ClientboundPlayerAbilitiesPacket(player.abilities))
        server.playerList.sendLevelInfo(player, dest)
        server.playerList.sendAllPlayerInfo(player)
        server.playerList.sendActivePlayerEffects(player)
        player.resetSentInfo()
        CriteriaTriggers.CHANGED_DIMENSION.trigger(player, from.dimension(), dest.dimension())

        val oldHeld = LongOpenHashSet(kept).apply { addAll(farOld) }
        kept.clear()
        val destHeld = CrossDimSender.switchHome(player, dest, from, oldHeld)
        FarChunkSender.adopt(player, dest, destHeld)
        FarChunkSender.refreshNow(player)
    }
}
