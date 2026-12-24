package dev.dominiklol.brokenportals.api

import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity

fun interface PortalListener {
    fun onPortal(portal: PortalControllerBlockEntity)
}