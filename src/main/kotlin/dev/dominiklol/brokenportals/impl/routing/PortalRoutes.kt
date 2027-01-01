package dev.dominiklol.brokenportals.impl.routing

import dev.dominiklol.brokenportals.api.PortalResult
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.compat.sable.ShipLocation
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.ServerGamePacketListenerImpl
import net.thebrokenscript.brokencore.api.network.PacketSender
import java.util.Collections
import java.util.WeakHashMap
import java.util.UUID
import dev.dominiklol.brokenportals.impl.far.FarChunkSender

object PortalRoutes {
    private val synced = Collections.newSetFromMap(WeakHashMap<ServerGamePacketListenerImpl, Boolean>())

    fun sync(player: ServerPlayer) {
        if (!synced.add(player.connection)) return
        for ([master, source] in PortalRouteData.get(player.serverLevel().server).routes(player.uuid)) {
            PacketSender.sendToPlayer(player, BPPackets.PORTAL_ROUTE_PACKET.of(PortalRouteUpdate(master, source)))
        }
    }

    fun address(portal: PortalControllerBlockEntity): GlobalPos? =
        portal.level?.let { GlobalPos.of(it.dimension(), portal.blockPos) }

    internal fun rememberShip(server: MinecraftServer, portal: PortalControllerBlockEntity) {
        PortalRouteData.get(server).rememberShip(address(portal) ?: return, ShipLocation.of(portal) ?: return)
    }

    fun configured(portal: PortalControllerBlockEntity): GlobalPos? {
        val pos = portal.linkedPos ?: return null
        return portal.targetDim?.let { GlobalPos.of(it, pos) }
    }

    fun matches(source: PortalControllerBlockEntity, target: PortalControllerBlockEntity): Boolean =
        when (source.linkMode) {
            PortalLinkMode.PAIR -> target.linkMode == PortalLinkMode.PAIR && configured(target) == address(source)
            PortalLinkMode.MASTER -> target.linkMode == PortalLinkMode.ENTRANCE && configured(target) == address(source)
            PortalLinkMode.ENTRANCE -> target.linkMode == PortalLinkMode.MASTER
        }

    private fun loaded(server: MinecraftServer, address: GlobalPos): PortalControllerBlockEntity? {
        val level = server.getLevel(address.dimension()) ?: return null
        if (!level.isLoaded(address.pos())) return null
        return level.getBlockEntity(address.pos()) as? PortalControllerBlockEntity
    }

    fun destination(server: MinecraftServer, portal: PortalControllerBlockEntity, player: ServerPlayer?): GlobalPos? {
        if (portal.linkMode == PortalLinkMode.MASTER && player != null) {
            val remembered = address(portal)?.let { PortalRouteData.get(server).routes(player.uuid)[it] }

            if (remembered != null) {
                val target = loaded(server, remembered)
                val level = server.getLevel(remembered.dimension())

                if (level != null && (!level.isLoaded(remembered.pos()) ||
                        (target != null && matches(portal, target) && portal.transformTo(target) != null))) {
                    return remembered
                }
            }
        }
        return configured(portal)
    }

    fun partner(server: MinecraftServer, portal: PortalControllerBlockEntity, player: ServerPlayer?): PortalControllerBlockEntity? {
        val target = destination(server, portal, player)?.let { loaded(server, it) } ?: return null
        return target.takeIf { matches(portal, it) }
    }

    fun entered(player: ServerPlayer, entrance: PortalControllerBlockEntity, exit: PortalControllerBlockEntity) {
        if (entrance.linkMode != PortalLinkMode.ENTRANCE || exit.linkMode != PortalLinkMode.MASTER) return

        val master = address(exit) ?: return
        val from = address(entrance) ?: return

        PortalRouteData.get(player.serverLevel().server).remember(player.uuid, master, from)

        PacketSender.sendToPlayer(player, BPPackets.PORTAL_ROUTE_PACKET.of(PortalRouteUpdate(master, from)))
    }

    internal fun setPersonal(server: MinecraftServer, id: UUID, master: GlobalPos, entrance: GlobalPos?) {
        val data = PortalRouteData.get(server)
        if (entrance == null) data.forget(id, master) else data.remember(id, master, entrance)
        val player = server.playerList.getPlayer(id) ?: return
        val packet = PortalRouteUpdate(master, entrance ?: master, clear = entrance == null, overridePrediction = true)
        PacketSender.sendToPlayer(player, BPPackets.PORTAL_ROUTE_PACKET.of(packet))
        FarChunkSender.refreshNow(player)
    }

    fun validate(portal: PortalControllerBlockEntity, mode: PortalLinkMode, target: PortalControllerBlockEntity?): String? {
        if (portal.isGunPortal) return "Gun portals cannot join an N:1 link"
        if (mode == PortalLinkMode.ENTRANCE && target == null) return "Choose a loaded master controller"
        if (target == null) return null
        if (target === portal) return "A portal cannot link to itself"

        if (!portal.mounted && !target.mounted) {
            val local = portal.orientation.toCanonical(target.blockPos.subtract(portal.blockPos))
            if (BlockPos.of(local.asLong()) != local) return "Controllers are too far apart for this orientation"
        }
        if (mode == PortalLinkMode.ENTRANCE && target.linkMode != PortalLinkMode.MASTER) return "Target is not an N:1 master"
        if (mode == PortalLinkMode.MASTER &&
            (target.linkMode != PortalLinkMode.ENTRANCE || configured(target) != address(portal))) {
            return "The default must be an entrance linked to this master"
        }

        return (PortalApi.checkCompatible(portal, target))?.let { "Incompatible aperture: $it" }
    }

    fun configure(portal: PortalControllerBlockEntity, mode: PortalLinkMode, target: PortalControllerBlockEntity?): String? {
        validate(portal, mode, target)?.let { return it }

        val level = portal.level as ServerLevel
        val exitOnly = portal.exitOnly

        if (mode == PortalLinkMode.ENTRANCE && target != null && portal.side == target.side &&
            portal.side != PortalSide.BOTH) {
            val facing = portal.orientation
            val result = PortalApi.setOrientation(portal, facing.copy(front = facing.front.opposite))
            if (result is PortalResult.Err) return "Cannot face the master: ${result.failure}"
            portal.side = if (portal.side == PortalSide.FRONT) PortalSide.BACK else PortalSide.FRONT
        }

        if (portal.linkMode == PortalLinkMode.PAIR && (portal.linkedPos != null || portal.partner() != null)) {
            PortalApi.unlink(portal)
        }

        portal.linkMode = mode
        portal.exitOnly = exitOnly
        portal.linked = target?.let { portal.orientation.toCanonical(it.blockPos.subtract(portal.blockPos)) }
        portal.linkedDim = target?.level?.dimension()?.takeIf { it != level.dimension() }
        portal.markChanged()
        PortalApi.refreshViewers(*listOfNotNull(portal, target).toTypedArray())

        return null
    }
}
