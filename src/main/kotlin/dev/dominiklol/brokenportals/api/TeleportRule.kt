package dev.dominiklol.brokenportals.api

import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import net.minecraft.core.Direction
import net.minecraft.world.entity.Entity

enum class TeleportDecision {
    ALLOW, REJECT, STOP_AT_PLANE
}

fun interface TeleportRule {
    fun decide(entity: Entity, from: PortalControllerBlockEntity, to: PortalControllerBlockEntity, face: Direction?): TeleportDecision
}
