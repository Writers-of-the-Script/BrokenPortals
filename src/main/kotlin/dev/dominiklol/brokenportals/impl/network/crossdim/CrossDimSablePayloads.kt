package dev.dominiklol.brokenportals.impl.network.crossdim

import io.netty.buffer.Unpooled
import net.minecraft.core.RegistryAccess
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.thebrokenscript.brokencore.api.network.PacketSender
import dev.dominiklol.brokenportals.impl.compat.sable.network.BPSablePackets
import dev.dominiklol.brokenportals.impl.compat.sable.network.crossdim.DimSablePayload

object CrossDimSablePayloads {
    private class Kind(val cls: Class<*>, val codec: StreamCodec<RegistryFriendlyByteBuf, CustomPacketPayload>)

    private val kinds: List<Kind> by lazy {
        listOf(
            "dev.ryanhcode.sable.network.packets.tcp.ClientboundStartTrackingSubLevelPacket",
            "dev.ryanhcode.sable.network.packets.tcp.ClientboundFinalizeSubLevelPacket",
            "dev.ryanhcode.sable.network.packets.tcp.ClientboundStopTrackingSubLevelPacket",
            "dev.ryanhcode.sable.network.packets.tcp.ClientboundChangeBoundsSubLevelPacket",
            "dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotInfoDualPacket",
            "dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotDualPacket",
        ).map { name ->
            val cls = Class.forName(name)
            @Suppress("UNCHECKED_CAST") Kind(
                cls,
                cls.getField("CODEC").get(null) as StreamCodec<RegistryFriendlyByteBuf, CustomPacketPayload>
            )
        }
    }

    fun send(player: ServerPlayer, dim: ResourceKey<Level>, payload: CustomPacketPayload) {
        val k = kinds.indexOfFirst { it.cls === payload.javaClass }
        require(k >= 0) { "${payload.javaClass.simpleName} can't be sent to another dimension" }
        val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), player.server.registryAccess())
        try {
            kinds[k].codec.encode(buf, payload)
            val bytes = ByteArray(buf.readableBytes())
            buf.readBytes(bytes)
            PacketSender.sendToPlayer(player, BPSablePackets.DIM_SABLE_PACKET.of(DimSablePayload(dim, k, bytes)))
        } finally {
            buf.release()
        }
    }

    fun decode(kind: Int, data: ByteArray, registries: RegistryAccess): CustomPacketPayload? {
        val k = kinds.getOrNull(kind) ?: return null
        val buf = RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(data), registries)
        try {
            return k.codec.decode(buf)
        } finally {
            buf.release()
        }
    }
}

