package dev.dominiklol.brokenportals.impl.network

import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.handling.PortalEntityCrossing
import dev.dominiklol.brokenportals.impl.data.PortalSnap
import dev.dominiklol.brokenportals.impl.mixin.features.portal.ChunkMapEntitiesAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.TrackedEntityCrossAccessor
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.network.EndecPacket
import net.thebrokenscript.brokencore.api.network.PacketHandlerContext
import net.thebrokenscript.brokencore.api.network.PacketSender

data class PortalPlayerSnap(
    val dimension: String,
    val id: Int,
    val uuid: String,
    val position: Vec3,
    val yaw: Float,
    val pitch: Float,
    val motion: Vec3,
) {
    companion object {
        val ENDEC: StructEndec<PortalPlayerSnap> = StructEndecBuilder.of(
            Endec.STRING.fieldOf("dimension", PortalPlayerSnap::dimension),
            Endec.VAR_INT.fieldOf("id", PortalPlayerSnap::id),
            Endec.STRING.fieldOf("uuid", PortalPlayerSnap::uuid),
            PortalSnap.POSITION.fieldOf("position", PortalPlayerSnap::position),
            Endec.FLOAT.fieldOf("yaw", PortalPlayerSnap::yaw),
            Endec.FLOAT.fieldOf("pitch", PortalPlayerSnap::pitch),
            PortalSnap.POSITION.fieldOf("motion", PortalPlayerSnap::motion),
            ::PortalPlayerSnap,
        )
    }
}

class PortalPlayerSnapPacket : EndecPacket<PortalPlayerSnapPacket, PortalPlayerSnap>(PortalPlayerSnap.ENDEC) {
    override val id = PortalsMod.id("portal_player_snap")

    override fun handle(data: PortalPlayerSnap, cx: PacketHandlerContext) {
        if (cx.isServerbound) return
        cx.enqueueWork { PortalEntityCrossing.onPlayerSnap(data) }
    }

    companion object {
        internal fun notifyObservers(player: ServerPlayer) {
            val level = player.serverLevel()
            val map = (level.chunkSource.chunkMap as ChunkMapEntitiesAccessor).`bp$getEntityMap`()
            val tracker = map.get(player.id) as? TrackedEntityCrossAccessor ?: return

            val observers = tracker.`bp$getSeenBy`().mapTo(linkedSetOf()) { it.player }
            observers.remove(player)
            if (observers.isEmpty()) return

            val data = PortalPlayerSnap(
                level.dimension().location().toString(), player.id, player.uuid.toString(),
                player.position(), player.yRot, player.xRot, player.deltaMovement
            )

            val packet = BPPackets.PORTAL_PLAYER_SNAP_PACKET.of(data)
            for (observer in observers) PacketSender.sendToPlayer(observer, packet)
        }
    }
}
