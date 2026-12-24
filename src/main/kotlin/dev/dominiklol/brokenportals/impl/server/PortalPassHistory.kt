package dev.dominiklol.brokenportals.impl.server

import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.phys.PortalCollision
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.RelativeMovement
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.util.*

@ForceRuntimeInit
object PortalPassHistory {
    private const val SIZE = 10
    private const val STUCK_TICKS = 4

    private val eyes = HashMap<UUID, ArrayDeque<Vec3>>()
    private val levels = HashMap<UUID, ServerLevel>()
    private val stuck = HashMap<UUID, Int>()
    private val lastMoves = HashMap<UUID, Move>()

    @JvmRecord
    data class Move(val level: ServerLevel, val tick: Long, val from: Vec3, val to: Vec3)

    init {
        PlatformUtil.onServerTickEnd(::tick)
        PlatformUtil.onPlayerLoggedOut {
            eyes.remove(it.uuid)
            levels.remove(it.uuid)
            stuck.remove(it.uuid)
            lastMoves.remove(it.uuid)
        }
    }

    @JvmStatic
    fun recentEyes(player: ServerPlayer): Collection<Vec3> =
        if (levels[player.uuid] === player.serverLevel()) eyes[player.uuid] ?: emptyList() else emptyList()

    @JvmStatic
    fun recordMove(player: ServerPlayer, level: ServerLevel, from: Vec3) {
        val to = player.eyePosition
        if (player.serverLevel() === level && from != to) {
            lastMoves[player.uuid] = Move(level, level.gameTime, from, to)
        }
    }

    fun lastMove(player: ServerPlayer): Move? = lastMoves[player.uuid]?.takeIf {
        it.level === player.serverLevel() && it.level.gameTime - it.tick in 0L..1L && it.to == player.eyePosition
    }

    @JvmStatic
    fun clear(player: ServerPlayer) {
        eyes[player.uuid]?.clear()
        stuck.remove(player.uuid)
        lastMoves.remove(player.uuid)
    }

    private fun tick(server: MinecraftServer) {
        for (player in server.playerList.players) {
            val priorLevel = levels.put(player.uuid, player.serverLevel())
            if (priorLevel != null && priorLevel !== player.serverLevel()) clear(player)
            val history = eyes.getOrPut(player.uuid) { ArrayDeque(SIZE + 1) }

            val back = if (player.isSpectator || player.isPassenger) null
            else PortalCollision.recoveryEye(player, history)

            if (back != null) {
                val n = (stuck[player.uuid] ?: 0) + 1
                stuck[player.uuid] = n
                if (n >= STUCK_TICKS) {
                    stuck.remove(player.uuid)
                    val feet = back.subtract(0.0, player.eyeHeight.toDouble(), 0.0)
                    player.connection.teleport(
                        feet.x, feet.y, feet.z, player.yRot, player.xRot, EnumSet.noneOf(RelativeMovement::class.java)
                    )
                    player.deltaMovement = Vec3.ZERO
                    player.fallDistance = 0f
                    clear(player)
                    continue
                }
            } else {
                stuck.remove(player.uuid)
            }

            history.addLast(player.eyePosition)
            while (history.size > SIZE) history.removeFirst()
        }
    }
}
