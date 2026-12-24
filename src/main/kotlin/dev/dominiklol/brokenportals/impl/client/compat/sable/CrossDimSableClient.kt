package dev.dominiklol.brokenportals.impl.client.compat.sable

import dev.ryanhcode.sable.network.tcp.SableTCPPacket
import foundry.veil.api.network.handler.ClientPacketContext
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.PacketSendListener
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.level.Level
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.compat.sable.network.crossdim.DimSablePayload
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimSablePayloads
import org.slf4j.LoggerFactory

object CrossDimSableClient {
    private val LOG = LoggerFactory.getLogger("Portal/CrossDimShips")
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    @JvmStatic
    fun onPayload(p: DimSablePayload) {
        if (!loaded) return
        val mc = Minecraft.getInstance()
        val conn = mc.connection ?: return
        val player = mc.player ?: return
        val world = ClientDimensions.get(p.dim) ?: return
        val payload = CrossDimSablePayloads.decode(p.kind, p.data, conn.registryAccess()) as? SableTCPPacket ?: return

        CrossDimShipRender.withSectionLevel(world.level) {
            ClientDimensions.within(world) {
                try {
                    payload.handle(Context(player, world.level))
                } catch (t: Throwable) {
                    LOG.warn("Applying {} to {} failed", payload.javaClass.simpleName, p.dim.location(), t)
                }
            }
        }
    }

    private class Context(private val player: LocalPlayer, private val level: Level) : ClientPacketContext {
        override fun client(): Minecraft = Minecraft.getInstance()
        override fun player(): LocalPlayer = player
        override fun level(): Level = level

        override fun createPacket(payload: CustomPacketPayload): Packet<*> = ServerboundCustomPayloadPacket(payload)

        override fun sendPacket(packet: Packet<*>, listener: PacketSendListener?) {
            Minecraft.getInstance().connection?.connection?.send(packet, listener)
        }

        override fun disconnect(reason: Component) {}
    }
}
