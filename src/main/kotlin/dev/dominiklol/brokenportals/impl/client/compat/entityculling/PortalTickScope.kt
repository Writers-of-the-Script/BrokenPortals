package dev.dominiklol.brokenportals.impl.client.compat.entityculling

object PortalTickScope {
    private var depth = 0

    @JvmStatic
    fun enter() {
        depth++
    }

    @JvmStatic
    fun exit() {
        depth--
    }

    @JvmStatic
    fun active(): Boolean {
        return depth > 0
    }
}
