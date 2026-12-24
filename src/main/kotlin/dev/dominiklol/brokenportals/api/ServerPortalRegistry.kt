package dev.dominiklol.brokenportals.api

import net.minecraft.server.level.ServerLevel
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import java.util.*

object ServerPortalRegistry {
    private val byLevel = WeakHashMap<ServerLevel, MutableSet<PortalControllerBlockEntity>>()

    fun add(be: PortalControllerBlockEntity) {
        val level = be.level as? ServerLevel ?: return
        byLevel.getOrPut(level) { Collections.newSetFromMap(IdentityHashMap()) }.add(be)
    }

    fun remove(be: PortalControllerBlockEntity) {
        val level = be.level as? ServerLevel ?: return
        byLevel[level]?.remove(be)
    }

    fun of(level: ServerLevel): List<PortalControllerBlockEntity> {
        val set = byLevel[level] ?: return emptyList()
        return if (set.isEmpty()) emptyList() else ArrayList(set)
    }
}