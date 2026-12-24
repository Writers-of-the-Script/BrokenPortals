package dev.dominiklol.brokenportals.impl.interact

import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import java.util.*
import kotlin.collections.iterator
import kotlin.math.abs

object PortalMenus {
    private class Entry(val menu: AbstractContainerMenu, val home: ServerLevel, val portal: BlockPos, val dest: ServerLevel)

    private val open = HashMap<UUID, Entry>()

    fun opened(player: ServerPlayer, menu: AbstractContainerMenu, home: ServerLevel, portal: BlockPos, dest: ServerLevel) {
        open[player.uuid] = Entry(menu, home, portal, dest)
    }

    @JvmStatic
    fun usersIn(level: Level): List<ServerPlayer> {
        if (open.isEmpty()) return emptyList()
        val server = (level as? ServerLevel)?.server ?: return emptyList()
        var out: MutableList<ServerPlayer>? = null
        for ((uuid, e) in open) {
            if (e.dest !== level) continue
            val p = server.playerList.getPlayer(uuid) ?: continue
            if (p.containerMenu !== e.menu) continue
            if (out == null) out = ArrayList(2)
            out += p
        }
        return out ?: emptyList()
    }

    fun forget(uuid: UUID) {
        open.remove(uuid)
    }

    @JvmStatic
    fun virtualEye(player: Player): Vec3? {
        if (player !is ServerPlayer || open.isEmpty()) return null
        val e = open[player.uuid] ?: return null
        if (player.containerMenu !== e.menu || player.serverLevel() !== e.home) {
            open.remove(player.uuid)
            return null
        }
        if (!e.home.isLoaded(e.portal)) return null
        val a = e.home.getBlockEntity(e.portal) as? PortalControllerBlockEntity ?: return null
        val b = PortalRoutes.partner(player.serverLevel().server, a, player) ?: return null
        val transform = a.transformTo(b) ?: return null
        val eye = player.eyePosition
        if (abs(a.portalPlane.signedDistance(eye)) > PortalInteractServer.MAX_PORTAL_DISTANCE) return null
        return transform.point(eye)
    }

    @JvmStatic
    fun canInteractWithBlock(player: Player, eye: Vec3, pos: BlockPos, extra: Double): Boolean {
        val r = player.blockInteractionRange() + extra
        return AABB(pos).distanceToSqr(eye) < r * r
    }

    @JvmStatic
    fun canInteractWithEntity(player: Player, eye: Vec3, box: AABB, extra: Double): Boolean {
        val r = player.entityInteractionRange() + extra
        return box.distanceToSqr(eye) < r * r
    }
}
