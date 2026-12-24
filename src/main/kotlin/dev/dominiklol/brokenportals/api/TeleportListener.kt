package dev.dominiklol.brokenportals.api

import net.minecraft.world.entity.Entity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity

fun interface TeleportListener {
    fun onTeleported(entity: Entity, from: PortalControllerBlockEntity, to: PortalControllerBlockEntity)
}