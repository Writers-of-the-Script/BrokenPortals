package dev.dominiklol.brokenportals.impl.interact

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimCapture
import dev.dominiklol.brokenportals.impl.mixin.features.portal.EntityCallbackAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.ServerGamePacketListenerAckAccessor
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.*
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.entity.EntityInLevelCallback
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

object PortalInteractServer {
    private val LOGGER = LogUtils.getLogger()

    const val MAX_PORTAL_DISTANCE = 8.0

    private var virtualDepth = 0

    @JvmStatic
    fun isVirtual(): Boolean = virtualDepth > 0

    @JvmStatic
    fun handle(player: ServerPlayer, action: PortalAction) {
        val home = player.serverLevel()
        if (PortalInteract.trace) LOGGER.info("[portal-interact] server received request via {} to {}", action.portal, action.destination)

        if (!home.isLoaded(action.portal)) return reject(player, action, "entrance chunk is unloaded")

        val a = home.getBlockEntity(action.portal) as? PortalControllerBlockEntity
            ?: return reject(player, action, "entrance controller is missing")

        val eye = player.eyePosition
        val entryDistance = a.portalPlane.signedDistance(eye)

        if (!PortalInteract.acceptsEntry(a, eye)) {
            return reject(player, action, "entrance unavailable: side=${a.side}, distance=$entryDistance, moving=${a.animating}")
        }

        if (abs(entryDistance) > MAX_PORTAL_DISTANCE) return reject(player, action, "entrance out of range: $entryDistance")

        val b = PortalRoutes.partner(home.server, a, player)
            ?: return reject(player, action, "destination unavailable: ${PortalRoutes.destination(home.server, a, player)}")

        val destination = PortalRoutes.address(b)
        if (destination != action.destination) return reject(player, action, "server route points to $destination")

        val transform = a.transformTo(b) ?: return reject(player, action, "portal apertures are incompatible")

        val dest = b.level as? ServerLevel ?: return reject(player, action, "destination level is unavailable")

        @Suppress("UNCHECKED_CAST")
        val packet = PortalInteract.unwrap(action.data, player.server.registryAccess()) as? Packet<ServerGamePacketListener>
            ?: return reject(player, action, "unknown interaction packet")

        if (packet is ServerboundInteractPacket && (packet.getTarget(home) === player || packet.getTarget(dest) === player)) {
            return reject(player, action, "cannot target the interacting player")
        }

        val cross = dest !== home
        val virtualEye = transform.point(eye)
        val (yaw, pitch) = transform.rotateLook(player.yRot, player.xRot)
        if (PortalInteract.trace) LOGGER.info("[portal-interact] server dispatching {} from {} to {}: entry distance={}, moving={}/{}, virtual eye={}",
            packet.javaClass.simpleName, action.portal, action.destination, entryDistance, a.animating, b.animating, virtualEye)

        val pose = VirtualPose.enter(player, if (cross) dest else null, virtualEye.subtract(0.0, player.eyeHeight.toDouble(), 0.0), yaw, pitch)
        val menuBefore = player.containerMenu
        virtualDepth++
        val ack = player.connection as ServerGamePacketListenerAckAccessor
        val ackBefore = ack.`bp$getAckBlockChangesUpTo`()
        ack.`bp$setAckBlockChangesUpTo`(-1)
        try {
            val blockTrace = if (PortalInteract.trace) traceBlockInput(player, dest, packet) else emptyMap()

            if (cross) {
                CrossDimCapture.run(player, { p -> route(player, dest, p) }) { packet.handle(player.connection) }
                val acked = ack.`bp$getAckBlockChangesUpTo`()
                if (acked > -1) CrossDimPackets.sendWrapped(player, dest.dimension(), ClientboundBlockChangedAckPacket(acked))
                ack.`bp$setAckBlockChangesUpTo`(ackBefore)
            } else {
                packet.handle(player.connection)
                ack.`bp$setAckBlockChangesUpTo`(maxOf(ackBefore, ack.`bp$getAckBlockChangesUpTo`()))
            }

            for ((pos, before) in blockTrace) {
                LOGGER.info("[portal-interact] block {} after handler: {} -> {}", pos, before,
                    if (dest.isLoaded(pos)) dest.getBlockState(pos) else null)
            }
        } catch (e: Exception) {
            LOGGER.warn("[portal] interaction through {} failed", action.portal, e)
            ack.`bp$setAckBlockChangesUpTo`(ackBefore)
        } finally {
            virtualDepth--
            pose.exit()
        }

        val menu = player.containerMenu
        if (menu !== menuBefore && menu !== player.inventoryMenu) PortalMenus.opened(player, menu, home, action.portal, dest)
    }

    private fun traceBlockInput(
        player: ServerPlayer, level: ServerLevel, packet: Packet<*>,
    ): Map<BlockPos, BlockState?> {
        val pos = when (packet) {
            is ServerboundUseItemOnPacket -> packet.hitResult.blockPos
            is ServerboundPlayerActionPacket -> packet.pos
            else -> return emptyMap()
        }

        val trace = linkedMapOf(pos to if (level.isLoaded(pos)) level.getBlockState(pos) else null)
        if (packet is ServerboundUseItemOnPacket) {
            val adjacent = pos.relative(packet.hitResult.direction)
            trace[adjacent] = if (level.isLoaded(adjacent)) level.getBlockState(adjacent) else null
        }

        LOGGER.info("[portal-interact] vanilla block checks: pos={}, state={}, eye={}, reach={}, border={}, mayInteract={}",
            pos, trace[pos], player.eyePosition, player.canInteractWithBlock(pos, 1.0),
            level.worldBorder.isWithinBounds(pos), level.mayInteract(player, pos))

        return trace
    }

    private fun reject(player: ServerPlayer, action: PortalAction, reason: String) {
        if (PortalInteract.trace) LOGGER.info("[portal-interact] server denied for {} at {} in {} (client destination {}): {}",
            player.gameProfile.name, action.portal, player.serverLevel().dimension().location(), action.destination, reason)
    }

    private fun route(player: ServerPlayer, dest: ServerLevel, p: Packet<*>) {
        if (CrossDimPackets.supports(p)) CrossDimPackets.sendWrapped(player, dest.dimension(), p)
        else player.connection.send(p)
    }

    private class VirtualPose private constructor(
        private val player: ServerPlayer,
        private val level: ServerLevel?,
        private val position: PortalInteract.Position,
        private val yRot: Float,
        private val xRot: Float,
        private val yHeadRot: Float,
        private val callback: EntityInLevelCallback
    ) {
        fun exit() {
            position.restore()
            player.yRot = yRot
            player.xRot = xRot
            player.yHeadRot = yHeadRot
            if (level != null) player.setServerLevel(level)
            player.setLevelCallback(callback)
        }

        companion object {
            fun enter(player: ServerPlayer, dest: ServerLevel?, feet: Vec3, yaw: Float, pitch: Float): VirtualPose {
                val saved = VirtualPose(
                    player, if (dest != null) player.serverLevel() else null, PortalInteract.Position(player),
                    player.yRot, player.xRot, player.yHeadRot,
                    (player as EntityCallbackAccessor).`bp$getLevelCallback`()
                )
                player.setLevelCallback(EntityInLevelCallback.NULL)
                if (dest != null) player.setServerLevel(dest)
                saved.position.moveTo(feet)
                player.yRot = yaw
                player.xRot = pitch
                player.yHeadRot = yaw
                return saved
            }
        }
    }
}