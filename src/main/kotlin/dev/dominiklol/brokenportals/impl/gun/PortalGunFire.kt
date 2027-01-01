package dev.dominiklol.brokenportals.impl.gun

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class PortalGunFire(val color: Int) {
    companion object {
        const val RESET = -1

        val ENDEC: StructEndec<PortalGunFire> = StructEndecBuilder.of(
            Endec.VAR_INT.fieldOf("color", PortalGunFire::color),
            ::PortalGunFire
        )
    }
}

