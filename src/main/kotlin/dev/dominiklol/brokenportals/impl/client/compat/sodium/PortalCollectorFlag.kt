package dev.dominiklol.brokenportals.impl.client.compat.sodium

interface PortalCollectorFlag {
    fun `bp$setPortal`(portal: Boolean)
    fun `bp$isPortal`() : Boolean
}
