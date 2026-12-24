package dev.dominiklol.brokenportals.impl.data

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class PortalViewingList(val portals: List<Long>) {
    companion object {
        val ENDEC: StructEndec<PortalViewingList> = StructEndecBuilder.of(
            Endec.LONG.listOf().fieldOf("portals", PortalViewingList::portals),
            ::PortalViewingList
        )
    }
}