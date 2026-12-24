package dev.dominiklol.brokenportals.impl.client.compat.entityculling

@Suppress("FunctionName")
interface PortalEntityVisibility {
    fun `bp$markPortalView`()
    fun `bp$needsPortalTick`(): Boolean
}
