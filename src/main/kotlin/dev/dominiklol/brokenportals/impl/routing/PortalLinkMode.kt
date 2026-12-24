package dev.dominiklol.brokenportals.impl.routing

enum class PortalLinkMode(val label: String) {
    PAIR("Portal pair"),
    MASTER("N:1 master"),
    ENTRANCE("N:1 entrance"),
}
