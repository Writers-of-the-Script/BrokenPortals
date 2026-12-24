package dev.dominiklol.brokenportals.impl.compat.simulated.network

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class StaffCarrySync(
    val playerMost: Long,
    val playerLeast: Long,
    val bodyMost: Long,
    val bodyLeast: Long,
    val data: List<Double>,
) {
    companion object {
        val ENDEC: StructEndec<StaffCarrySync> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("playerMost", StaffCarrySync::playerMost),
            Endec.LONG.fieldOf("playerLeast", StaffCarrySync::playerLeast),
            Endec.LONG.fieldOf("bodyMost", StaffCarrySync::bodyMost),
            Endec.LONG.fieldOf("bodyLeast", StaffCarrySync::bodyLeast),
            Endec.DOUBLE.listOf().fieldOf("data", StaffCarrySync::data),
            ::StaffCarrySync
        )
    }
}
