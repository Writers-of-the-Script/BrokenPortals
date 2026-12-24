package dev.dominiklol.brokenportals.impl.client.interact

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.interact.PortalAction
import dev.dominiklol.brokenportals.impl.interact.PortalInteract
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.AbstractClientPlayerLevelAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.EntityCallbackAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.EntityInvoker
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.Connection
import net.minecraft.network.protocol.Packet
import net.minecraft.world.level.entity.EntityInLevelCallback
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.thebrokenscript.brokencore.api.network.PacketSender

object PortalInteraction {
    private val LOGGER = LogUtils.getLogger()

    @JvmStatic
    var active: PortalPick.Target? = null
        private set

    @JvmStatic
    fun <T> around(original: () -> T): T = aroundInput(null, original)

    @JvmStatic
    fun <T> aroundInput(input: String?, original: () -> T): T {
        val t = PortalPick.target
        if (input != null && PortalInteract.trace) {
            LOGGER.info("[portal-interact] client {}: entrance={}, target={}, hit={}",
                input, t?.a?.blockPos, t?.inner?.type, t?.inner?.location)
        }

        if (t == null) return original()
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return original()

        if (t.a.level !== player.level() || !PortalInteract.acceptsEntry(t.a, player.eyePosition) ||
            PortalRouteClient.partner(t.a) !== t.b) {
            if (input != null && PortalInteract.trace) {
                LOGGER.info("[portal-interact] client {}: portal target changed before input", input)
            }
            return original()
        }

        val inner = t.inner
        val hit = if (inner is EntityHitResult && inner.entity === player) {
            BlockHitResult.miss(inner.location, Direction.getNearest(player.lookAngle), BlockPos.containing(inner.location))
        } else {
            inner
        }

        val savedHit = mc.hitResult
        val savedEntity = mc.crosshairPickEntity
        mc.hitResult = hit
        mc.crosshairPickEntity = (hit as? EntityHitResult)?.entity

        val pose = VirtualPose.enter(player, t)
        active = t
        try {
            val w = t.world
            return if (w != null) {
                ClientDimensions.within(w) { original() }
            } else {
                original()
            }
        } finally {
            active = null
            pose.exit()
            mc.hitResult = savedHit
            mc.crosshairPickEntity = savedEntity
        }
    }

    @JvmStatic
    fun wrap(connection: Connection, packet: Packet<*>): Boolean {
        val t = active ?: return false
        if (!PortalInteract.supports(packet)) return false
        val conn = Minecraft.getInstance().connection ?: return false
        if (conn.connection !== connection) return false

        val destination = PortalRoutes.address(t.b) ?: return true
        val data = PortalInteract.wrap(packet, conn.registryAccess())

        PacketSender.sendToServer(BPPackets.PORTAL_ACTION_PACKET.of(PortalAction(t.a.blockPos, destination, data)))

        if (PortalInteract.trace) {
            LOGGER.info("[portal-interact] client wrapped {} via {} to {}",
                packet.javaClass.simpleName, t.a.blockPos, destination)
        }
        return true
    }

    private class VirtualPose private constructor(
        private val player: LocalPlayer,
        private val level: ClientLevel?,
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
            if (level != null) setLevel(player, level)
            player.setLevelCallback(callback)
        }

        companion object {
            fun enter(player: LocalPlayer, t: PortalPick.Target): VirtualPose {
                val dest = t.world?.level

                val saved = VirtualPose(
                    player, if (dest != null) player.clientLevel else null, PortalInteract.Position(player),
                    player.yRot, player.xRot, player.yHeadRot,
                    (player as EntityCallbackAccessor).`bp$getLevelCallback`()
                )

                player.setLevelCallback(EntityInLevelCallback.NULL)
                if (dest != null) setLevel(player, dest)
                val eye = t.transform.point(player.eyePosition)
                val (yaw, pitch) = t.transform.rotateLook(player.yRot, player.xRot)

                saved.position.moveTo(eye.subtract(0.0, player.eyeHeight.toDouble(), 0.0))

                player.yRot = yaw
                player.xRot = pitch
                player.yHeadRot = yaw
                return saved
            }

            private fun setLevel(player: LocalPlayer, level: ClientLevel) {
                (player as EntityInvoker).`bp$setLevel`(level)
                (player as AbstractClientPlayerLevelAccessor).`bp$setClientLevel`(level)
            }
        }
    }
}

