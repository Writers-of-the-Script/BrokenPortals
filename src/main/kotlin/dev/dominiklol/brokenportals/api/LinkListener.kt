package dev.dominiklol.brokenportals.api

import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity

fun interface LinkListener {
    fun onLinked(a: PortalControllerBlockEntity, b: PortalControllerBlockEntity)
}