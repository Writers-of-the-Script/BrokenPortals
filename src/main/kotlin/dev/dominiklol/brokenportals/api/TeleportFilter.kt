package dev.dominiklol.brokenportals.api

import net.minecraft.world.entity.Entity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity

fun interface TeleportFilter {
    fun allow(entity: Entity, from: PortalControllerBlockEntity, to: PortalControllerBlockEntity): Boolean
}