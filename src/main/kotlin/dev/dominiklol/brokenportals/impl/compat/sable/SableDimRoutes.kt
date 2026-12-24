package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.sublevel.ServerSubLevel
import foundry.veil.api.network.VeilPacketManager
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.network.protocol.game.ClientboundBundlePacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimSablePayloads
import org.slf4j.LoggerFactory
import java.util.*

object SableDimRoutes {
    private val LOG = LoggerFactory.getLogger("Portal/SableDimRoutes")

    const val HOLD_UDP_TICKS = 10

    private val switchedAt = HashMap<UUID, Int>()

    @JvmStatic
    fun markSwitched(player: ServerPlayer) {
        switchedAt[player.uuid] = player.server.tickCount
        if (switchedAt.size > 64) switchedAt.values.removeIf { player.server.tickCount - it > HOLD_UDP_TICKS }
    }

    @JvmStatic
    fun holdUdp(player: ServerPlayer): Boolean {
        val at = switchedAt[player.uuid] ?: return false
        if (player.server.tickCount - at <= HOLD_UDP_TICKS) return true
        switchedAt.remove(player.uuid)
        return false
    }

    @JvmStatic
    fun player(level: ServerLevel, player: ServerPlayer): VeilPacketManager.PacketSink =
        VeilPacketManager.PacketSink { packet -> send(level, player, packet) }

    @JvmStatic
    fun serverWide(level: ServerLevel, sub: ServerSubLevel): VeilPacketManager.PacketSink =
        VeilPacketManager.PacketSink { packet ->
            val players = level.server.playerList
            for (uuid in sub.trackingPlayers) {
                val player = players.getPlayer(uuid) ?: continue
                send(level, player, packet)
            }
        }

    private fun send(level: ServerLevel, player: ServerPlayer, packet: Packet<*>) {
        if (player.level() === level) {
            player.connection.send(packet)
            return
        }
        val dim = level.dimension()
        forEachPayload(packet) { payload ->
            try {
                CrossDimSablePayloads.send(player, dim, payload)
            } catch (_: IllegalArgumentException) {
                LOG.debug("Dropped {} for {} (player is in {})", payload.javaClass.simpleName, dim.location(), player.level().dimension().location())
            }
        }
    }

    private inline fun forEachPayload(packet: Packet<*>, action: (CustomPacketPayload) -> Unit) {
        when (packet) {
            is ClientboundCustomPayloadPacket -> action(packet.payload())
            is ClientboundBundlePacket -> for (p in packet.subPackets()) if (p is ClientboundCustomPayloadPacket) action(p.payload())
            else -> {}
        }
    }
}
