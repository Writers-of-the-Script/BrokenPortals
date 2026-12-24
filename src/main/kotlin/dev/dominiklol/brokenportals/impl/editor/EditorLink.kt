package dev.dominiklol.brokenportals.impl.editor

import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class EditorLink(val linked: Boolean, val pos: Long, val dim: String, val both: Boolean, val mode: PortalLinkMode = PortalLinkMode.PAIR) {
    companion object {
        private val LINK_MODE = Endec.VAR_INT.xmap({ id -> PortalLinkMode.entries.getOrElse(id) { PortalLinkMode.PAIR } }, { mode: PortalLinkMode -> mode.ordinal })

        val ENDEC: StructEndec<EditorLink> = StructEndecBuilder.of(
            Endec.BOOLEAN.fieldOf("linked", EditorLink::linked),
            Endec.LONG.fieldOf("pos", EditorLink::pos),
            Endec.STRING.fieldOf("dim", EditorLink::dim),
            Endec.BOOLEAN.fieldOf("both", EditorLink::both),
            LINK_MODE.fieldOf("mode", EditorLink::mode),
            ::EditorLink
        )
    }
}