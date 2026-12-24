package dev.dominiklol.brokenportals.impl.compat.simulated.network

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class RopeRemapSync(val idMost: Long, val idLeast: Long, val data: List<Double>) {
    companion object {
        val ENDEC: StructEndec<RopeRemapSync> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("idMost", RopeRemapSync::idMost),
            Endec.LONG.fieldOf("idLeast", RopeRemapSync::idLeast),
            Endec.DOUBLE.listOf().fieldOf("data", RopeRemapSync::data),
            ::RopeRemapSync
        )
    }
}
