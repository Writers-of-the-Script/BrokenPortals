package dev.dominiklol.brokenportals.impl.compat.sable

import net.minecraft.client.Minecraft
import net.minecraft.world.level.Level
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.ClientPacketListenerLevelAccessor

object SablePacketLevel {
    @JvmStatic
    fun client(fallback: Level): Level {
        val connection = Minecraft.getInstance().connection

        if (connection != null) {
            val level = (connection as ClientPacketListenerLevelAccessor).`bp$getLevel`()

            if (level != null) return level
        }

        return fallback
    }
}
