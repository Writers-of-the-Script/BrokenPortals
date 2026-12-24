package dev.dominiklol.brokenportals.impl.interact

import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import io.netty.buffer.Unpooled
import net.minecraft.core.RegistryAccess
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundInteractPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3

import java.lang.Boolean.getBoolean as JGetBool

object PortalInteract {
    internal val trace = JGetBool("brokenportals.traceInteractions")

    internal fun acceptsEntry(portal: PortalControllerBlockEntity, eye: Vec3): Boolean =
        !portal.isRemoved && portal.shouldRender && portal.acceptsFrom(eye)

    internal class Position(private val player: Player) {
        private val feet = player.position()
        private val box = player.boundingBox
        private val tickStart = Vec3(player.xo, player.yo, player.zo)
        private val renderStart = Vec3(player.xOld, player.yOld, player.zOld)

        fun moveTo(destination: Vec3) {
            player.setPosRaw(destination.x, destination.y, destination.z)
            player.boundingBox = box.move(destination.subtract(feet))
            player.xo = destination.x; player.yo = destination.y; player.zo = destination.z
            player.xOld = destination.x; player.yOld = destination.y; player.zOld = destination.z
        }

        fun restore() {
            player.setPosRaw(feet.x, feet.y, feet.z)
            player.boundingBox = box
            player.xo = tickStart.x; player.yo = tickStart.y; player.zo = tickStart.z
            player.xOld = renderStart.x; player.yOld = renderStart.y; player.zOld = renderStart.z
        }
    }

    @JvmRecord
    private data class Kind(val cls: Class<*>, val codec: StreamCodec<RegistryFriendlyByteBuf, Packet<*>>)

    private val kinds: List<Kind> = listOf(
        kind(ServerboundPlayerActionPacket::class.java, ServerboundPlayerActionPacket.STREAM_CODEC),
        kind(ServerboundUseItemOnPacket::class.java, ServerboundUseItemOnPacket.STREAM_CODEC),
        kind(ServerboundUseItemPacket::class.java, ServerboundUseItemPacket.STREAM_CODEC),
        kind(ServerboundInteractPacket::class.java, ServerboundInteractPacket.STREAM_CODEC),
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
        require(k >= 0) { "${packet.javaClass.simpleName} can't be sent through a portal" }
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

    fun unwrap(data: ByteArray, registries: RegistryAccess): Packet<*>? {
        val buf = RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(data), registries)
        try {
            val k = buf.readByte().toInt()
            if (k !in kinds.indices) return null
            return kinds[k].codec.decode(buf)
        } finally {
            buf.release()
        }
    }
}

