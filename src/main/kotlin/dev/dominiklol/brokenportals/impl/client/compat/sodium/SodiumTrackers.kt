package dev.dominiklol.brokenportals.impl.client.compat.sodium

import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions

object SodiumTrackers {
    @JvmStatic
    fun levelOf(tracker: ChunkTracker): ClientLevel? {
        val mc = Minecraft.getInstance()
        mc.level?.let { if (ChunkTrackerHolder.get(it) === tracker) return it }
        for (level in ClientDimensions.allLevels()) {
            if (ChunkTrackerHolder.get(level) === tracker) return level
        }
        return null
    }
}