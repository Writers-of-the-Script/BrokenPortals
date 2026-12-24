package dev.dominiklol.brokenportals.impl.network.crossdim

import io.netty.buffer.Unpooled
import io.wispforest.endec.Endec
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.Registries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.*
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.minecraft.world.level.dimension.DimensionType
import net.thebrokenscript.brokencore.api.network.PacketSender
import dev.dominiklol.brokenportals.impl.crossdim.DimClosePayload
import dev.dominiklol.brokenportals.impl.crossdim.DimOpenPayload
import dev.dominiklol.brokenportals.impl.crossdim.DimPacketPayload
import dev.dominiklol.brokenportals.impl.registry.BPPackets

// i did these packets this way to keep them condensed and because of kinds

object CrossDimPackets {

    @JvmField
    val RESOURCE_LOCATION: Endec<ResourceLocation> =
        Endec.STRING.xmap(ResourceLocation::parse, ResourceLocation::toString)

    @JvmField
    val DIMENSION: Endec<ResourceKey<Level>> =
        RESOURCE_LOCATION.xmap({ ResourceKey.create(Registries.DIMENSION, it) }, ResourceKey<Level>::location)

    @JvmField
    val DIMENSION_TYPE: Endec<ResourceKey<DimensionType>> = RESOURCE_LOCATION.xmap(
        { ResourceKey.create(Registries.DIMENSION_TYPE, it) }, ResourceKey<DimensionType>::location
    )

    private class Kind(val cls: Class<*>, val codec: StreamCodec<RegistryFriendlyByteBuf, Packet<*>>)

    private val kinds: List<Kind> = listOf(
        kind(ClientboundLevelChunkWithLightPacket::class.java, ClientboundLevelChunkWithLightPacket.STREAM_CODEC),
        kind(ClientboundForgetLevelChunkPacket::class.java, ClientboundForgetLevelChunkPacket.STREAM_CODEC),
        kind(ClientboundLightUpdatePacket::class.java, ClientboundLightUpdatePacket.STREAM_CODEC),
        kind(ClientboundBlockUpdatePacket::class.java, ClientboundBlockUpdatePacket.STREAM_CODEC),
        kind(ClientboundSectionBlocksUpdatePacket::class.java, ClientboundSectionBlocksUpdatePacket.STREAM_CODEC),
        kind(ClientboundBlockEntityDataPacket::class.java, ClientboundBlockEntityDataPacket.STREAM_CODEC),
        kind(ClientboundBlockEventPacket::class.java, ClientboundBlockEventPacket.STREAM_CODEC),
        kind(ClientboundBlockDestructionPacket::class.java, ClientboundBlockDestructionPacket.STREAM_CODEC),
        kind(ClientboundBlockChangedAckPacket::class.java, ClientboundBlockChangedAckPacket.STREAM_CODEC),
        kind(ClientboundSoundPacket::class.java, ClientboundSoundPacket.STREAM_CODEC),
        kind(ClientboundSoundEntityPacket::class.java, ClientboundSoundEntityPacket.STREAM_CODEC),

        // particles / level events
        kind(ClientboundLevelParticlesPacket::class.java, ClientboundLevelParticlesPacket.STREAM_CODEC),
        kind(ClientboundLevelEventPacket::class.java, ClientboundLevelEventPacket.STREAM_CODEC),

        // entities
        kind(ClientboundAddEntityPacket::class.java, ClientboundAddEntityPacket.STREAM_CODEC),
        kind(ClientboundAddExperienceOrbPacket::class.java, ClientboundAddExperienceOrbPacket.STREAM_CODEC),
        kind(ClientboundRemoveEntitiesPacket::class.java, ClientboundRemoveEntitiesPacket.STREAM_CODEC),
        kind(ClientboundMoveEntityPacket.Pos::class.java, ClientboundMoveEntityPacket.Pos.STREAM_CODEC),
        kind(ClientboundMoveEntityPacket.PosRot::class.java, ClientboundMoveEntityPacket.PosRot.STREAM_CODEC),
        kind(ClientboundMoveEntityPacket.Rot::class.java, ClientboundMoveEntityPacket.Rot.STREAM_CODEC),
        kind(ClientboundTeleportEntityPacket::class.java, ClientboundTeleportEntityPacket.STREAM_CODEC),
        kind(ClientboundSetEntityMotionPacket::class.java, ClientboundSetEntityMotionPacket.STREAM_CODEC),
        kind(ClientboundRotateHeadPacket::class.java, ClientboundRotateHeadPacket.STREAM_CODEC),
        kind(ClientboundSetEntityDataPacket::class.java, ClientboundSetEntityDataPacket.STREAM_CODEC),
        kind(ClientboundUpdateAttributesPacket::class.java, ClientboundUpdateAttributesPacket.STREAM_CODEC),
        kind(ClientboundSetEquipmentPacket::class.java, ClientboundSetEquipmentPacket.STREAM_CODEC),
        kind(ClientboundSetPassengersPacket::class.java, ClientboundSetPassengersPacket.STREAM_CODEC),
        kind(ClientboundSetEntityLinkPacket::class.java, ClientboundSetEntityLinkPacket.STREAM_CODEC),
        kind(ClientboundAnimatePacket::class.java, ClientboundAnimatePacket.STREAM_CODEC),
        kind(ClientboundEntityEventPacket::class.java, ClientboundEntityEventPacket.STREAM_CODEC),
        kind(ClientboundHurtAnimationPacket::class.java, ClientboundHurtAnimationPacket.STREAM_CODEC),
        kind(ClientboundDamageEventPacket::class.java, ClientboundDamageEventPacket.STREAM_CODEC),
        kind(ClientboundTakeItemEntityPacket::class.java, ClientboundTakeItemEntityPacket.STREAM_CODEC),
        kind(ClientboundProjectilePowerPacket::class.java, ClientboundProjectilePowerPacket.STREAM_CODEC),
    )

    @Suppress("UNCHECKED_CAST")
    private fun kind(cls: Class<*>, codec: StreamCodec<*, *>) =
        Kind(cls, codec as StreamCodec<RegistryFriendlyByteBuf, Packet<*>>)

    private fun kindOf(packet: Packet<*>): Int {
        val cls = packet.javaClass
        for (i in kinds.indices) if (kinds[i].cls === cls) return i
        return -1
    }

    @JvmStatic
    fun supports(packet: Packet<*>): Boolean = kindOf(packet) >= 0

    fun wrap(packet: Packet<*>, registries: RegistryAccess): ByteArray {
        val k = kindOf(packet)
        require(k >= 0) { "${packet.javaClass.simpleName} can't be sent to another dimension" }
        val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), registries)
        try {
            buf.writeByte(k)
            kinds[k].codec.encode(buf, packet)
            val out = ByteArray(buf.readableBytes())
            buf.readBytes(out)
            return out
        } finally {
            buf.release()
        }
    }

    fun unwrap(data: ByteArray, registries: RegistryAccess): Packet<*> {
        val buf = RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(data), registries)
        try {
            return kinds[buf.readByte().toInt()].codec.decode(buf)
        } finally {
            buf.release()
        }
    }


    fun sendOpen(player: ServerPlayer, data: DimOpenPayload) =
        PacketSender.sendToPlayer(player, BPPackets.DIM_OPEN_PACKET.of(data))

    fun sendClose(player: ServerPlayer, data: DimClosePayload) =
        PacketSender.sendToPlayer(player, BPPackets.DIM_CLOSE_PACKET.of(data))

    @JvmStatic
    fun sendWrapped(player: ServerPlayer, dim: ResourceKey<Level>, packet: Packet<*>) {
        if (packet is ClientboundBundlePacket) {
            for (sub in packet.subPackets()) sendWrapped(player, dim, sub)
            return
        }

        if (!supports(packet)) return

        val data = DimPacketPayload(dim, wrap(packet, player.server.registryAccess()))

        PacketSender.sendToPlayer(player, BPPackets.DIM_PACKET_PACKET.of(data))
    }
}

