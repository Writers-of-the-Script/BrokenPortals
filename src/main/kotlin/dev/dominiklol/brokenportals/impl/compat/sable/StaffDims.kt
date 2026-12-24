package dev.dominiklol.brokenportals.impl.compat.sable

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import org.joml.Vector3dc
import java.util.*

object StaffDims {
    @JvmStatic
    fun levelOf(player: ServerPlayer, fallback: ServerLevel, ship: UUID?): ServerLevel {
        if (ship == null) return fallback
        if (SubLevelContainer.getContainer(fallback)?.getSubLevel(ship) != null) return fallback
        for (level in player.server.allLevels) {
            if (level === fallback) continue
            if (SubLevelContainer.getContainer(level)?.getSubLevel(ship) != null) return level
        }
        return fallback
    }

    @JvmStatic
    fun anchorOnShip(level: ServerLevel, ship: UUID, anchor: Vector3dc): Boolean {
        val sub = SubLevelContainer.getContainer(level)?.getSubLevel(ship) ?: return false
        return sub.plot.contains(anchor)
    }

    @JvmStatic
    fun allLevels(player: ServerPlayer): Iterable<ServerLevel> = player.server.allLevels

    @JvmStatic
    fun player(level: ServerLevel, id: UUID): ServerPlayer? =
        level.getPlayerByUUID(id) as? ServerPlayer ?: level.server.playerList.getPlayer(id)
}
