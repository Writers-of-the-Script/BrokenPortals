package dev.dominiklol.brokenportals.impl.client.crossdim

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.client.renderer.PortalExitSmoothing
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRoll
import dev.dominiklol.brokenportals.impl.compat.highspeed.HighSpeedCompat
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.AbstractClientPlayerLevelAccessor
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.ClientPacketListenerLevelAccessor
import dev.dominiklol.brokenportals.impl.mixin.features.portal.EntityInvoker
import dev.dominiklol.brokenportals.impl.phys.PortalFling
import dev.dominiklol.brokenportals.impl.server.PortalTeleport
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.resources.ResourceKey
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3

object SeamlessDimSwitch {
    private val LOGGER = LogUtils.getLogger()

    private const val TIMEOUT_TICKS = 100

    private class Pending(
        val portal: BlockPos,
        val newDim: ResourceKey<Level>,
        var oldWorld: ClientDimensions.World,
        val startTick: Int,
        val before: PlayerState,
        val entrance: PortalControllerBlockEntity,
        val from: Vec3,
        val slideBefore: Vec3?,
        val slideAfter: Vec3?,
    )

    private var pending: Pending? = null

    @JvmStatic
    val isPending: Boolean get() = pending != null

    fun begin(
        player: LocalPlayer, entrance: PortalControllerBlockEntity, exitController: PortalControllerBlockEntity,
        target: ClientDimensions.World, transform: PortalTransform, from: Vec3, eye: Vec3, partial: Float
    ): Boolean {
        val mc = Minecraft.getInstance()
        val oldLevel = mc.level ?: return false
        val conn = mc.connection ?: return false
        if (pending != null || target.closed) return false
        val placement =
            PortalTeleport.findClientExit(player, target.level, entrance, exitController, transform, from, eye)
                ?: return false
        val before = PlayerState.capture(player)
        val slideBefore = HighSpeedCompat.captureClient()
        val acc = conn as ClientPacketListenerLevelAccessor

        val old = ClientDimensions.swapMain(target)
        moveEntity(player, oldLevel, target.level)
        acc.`bp$setLevel`(oldLevel)

        PortalTeleport.teleportClient(player, transform, partial = partial)
        PortalTeleport.shiftClient(player, placement.spot.subtract(player.position()))
        PortalTeleport.smoothClientExit(player, exitController, placement, transform, partial)
        if (placement.side != 0) player.deltaMovement = PortalFling.exitVelocity(
            player.deltaMovement,
            exitController.portalPlane.normal.scale(placement.side.toDouble())
        )

        target.level.chunkSource.updateViewCenter(
            SectionPos.blockToSectionCoord(player.x), SectionPos.blockToSectionCoord(player.z)
        )

        pending = Pending(
            entrance.blockPos, target.dim, old, player.tickCount, before, entrance, from,
            slideBefore, HighSpeedCompat.captureClient()
        )
        return true
    }

    fun confirmed(dim: ResourceKey<Level>) {
        val p = pending
        if (p != null && p.newDim == dim) {
            pending = null
            val mc = Minecraft.getInstance()
            (mc.connection as ClientPacketListenerLevelAccessor?)?.`bp$setLevel`(mc.level)
            return
        }
        if (p != null) revert(p)
        serverSwitch(dim)
    }

    private fun serverSwitch(dim: ResourceKey<Level>) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val oldLevel = mc.level ?: return
        if (oldLevel.dimension() == dim) return
        val target = ClientDimensions.get(dim) ?: run {
            LOGGER.error("[portal] the server moved us to {} but there's no client copy of it", dim.location())
            return
        }
        if (player.isPassenger) player.removeVehicle()
        ClientDimensions.swapMain(target)
        moveEntity(player, oldLevel, target.level)
        (mc.connection as ClientPacketListenerLevelAccessor?)?.`bp$setLevel`(target.level)
        PortalRoll.reset()
        PortalExitSmoothing.reset()
        target.level.chunkSource.updateViewCenter(
            SectionPos.blockToSectionCoord(player.x), SectionPos.blockToSectionCoord(player.z)
        )
    }

    @JvmOverloads
    fun rejected(portal: BlockPos, forceStop: Boolean = false): Boolean {
        val p = pending ?: return false
        if (p.portal != portal) return false
        revert(p, stop = true, forceStop = forceStop)
        return true
    }

    fun tick() {
        val p = pending ?: return
        val player = Minecraft.getInstance().player ?: run { pending = null; return }
        if (player.tickCount - p.startTick > TIMEOUT_TICKS) {
            LOGGER.warn("[portal] no answer from the server for the dimension switch through {}, going back", p.portal)
            revert(p, stop = true)
        }
    }

    private fun revert(p: Pending, stop: Boolean = false, forceStop: Boolean = false) {
        pending = null
        PortalRouteClient.rejectArrival(p.portal)

        PortalExitSmoothing.reset()

        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val newLevel = mc.level ?: return

        if (p.oldWorld.closed) {
            (mc.connection as ClientPacketListenerLevelAccessor?)?.`bp$setLevel`(newLevel)
            return
        }

        ClientDimensions.swapMain(p.oldWorld)
        moveEntity(player, newLevel, p.oldWorld.level)
        (mc.connection as ClientPacketListenerLevelAccessor?)?.`bp$setLevel`(p.oldWorld.level)

        HighSpeedCompat.restoreClient(p.slideBefore, p.slideAfter)

        if (stop) {
            p.before.restore(player)
            PortalRoll.reset()
            if (!forceStop) PortalTeleport.stopAtPlane(player, p.entrance.portalPlane, p.from)
            p.oldWorld.level.chunkSource.updateViewCenter(
                SectionPos.blockToSectionCoord(player.x), SectionPos.blockToSectionCoord(player.z)
            )
        }
    }

    private fun moveEntity(player: LocalPlayer, from: ClientLevel, to: ClientLevel) {
        from.removeEntity(player.id, Entity.RemovalReason.CHANGED_DIMENSION)
        (player as EntityInvoker).`bp$unsetRemoved`()
        (player as EntityInvoker).`bp$setLevel`(to)
        (player as AbstractClientPlayerLevelAccessor).`bp$setClientLevel`(to)
        to.addEntity(player)
    }

    private class PlayerState(
        val x: Double, val y: Double, val z: Double,
        val xo: Double, val yo: Double, val zo: Double,
        val xOld: Double, val yOld: Double, val zOld: Double,
        val yRot: Float, val yRotO: Float, val xRot: Float, val xRotO: Float,
        val yHeadRot: Float, val yHeadRotO: Float, val yBodyRot: Float, val yBodyRotO: Float,
        val yBob: Float, val yBobO: Float, val xBob: Float, val xBobO: Float,
        val fallDistance: Float, val motion: Vec3,
        val cloak: Vec3, val cloakOld: Vec3,
    ) {
        fun restore(p: LocalPlayer) {
            p.setPos(x, y, z)
            p.xo = xo; p.yo = yo; p.zo = zo

            p.xOld = xOld; p.yOld = yOld; p.zOld = zOld

            p.yRot = yRot; p.yRotO = yRotO; p.xRot = xRot; p.xRotO = xRotO

            p.yHeadRot = yHeadRot; p.yHeadRotO = yHeadRotO; p.yBodyRot = yBodyRot; p.yBodyRotO = yBodyRotO

            p.yBob = yBob; p.yBobO = yBobO; p.xBob = xBob; p.xBobO = xBobO

            p.xCloak = cloak.x; p.yCloak = cloak.y; p.zCloak = cloak.z

            p.xCloakO = cloakOld.x; p.yCloakO = cloakOld.y; p.zCloakO = cloakOld.z

            p.fallDistance = fallDistance

            p.deltaMovement = motion
        }

        companion object {
            fun capture(p: LocalPlayer) = PlayerState(
                p.x, p.y, p.z, p.xo, p.yo, p.zo, p.xOld, p.yOld, p.zOld,
                p.yRot, p.yRotO, p.xRot, p.xRotO,
                p.yHeadRot, p.yHeadRotO, p.yBodyRot, p.yBodyRotO,
                p.yBob, p.yBobO, p.xBob, p.xBobO,
                p.fallDistance, p.deltaMovement,
                Vec3(p.xCloak, p.yCloak, p.zCloak), Vec3(p.xCloakO, p.yCloakO, p.zCloakO),
            )
        }
    }
}
