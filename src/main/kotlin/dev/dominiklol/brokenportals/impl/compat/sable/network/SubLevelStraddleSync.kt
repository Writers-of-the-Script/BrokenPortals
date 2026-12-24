package dev.dominiklol.brokenportals.impl.compat.sable.network

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class SubLevelStraddleSync(
    val idMost: Long,
    val idLeast: Long,
    val portal: Long,
    val kind: Int,
    val data: List<Double>,
) {
    companion object {
        const val START = 0
        const val END = 1
        const val FLIP = 2

        val ENDEC: StructEndec<SubLevelStraddleSync> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("idMost", SubLevelStraddleSync::idMost),
            Endec.LONG.fieldOf("idLeast", SubLevelStraddleSync::idLeast),
            Endec.LONG.fieldOf("portal", SubLevelStraddleSync::portal),
            Endec.INT.fieldOf("kind", SubLevelStraddleSync::kind),
            Endec.DOUBLE.listOf().fieldOf("data", SubLevelStraddleSync::data),
            ::SubLevelStraddleSync
        )
    }
}
