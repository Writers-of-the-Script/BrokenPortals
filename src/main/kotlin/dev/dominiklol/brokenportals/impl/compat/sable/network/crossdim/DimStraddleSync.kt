package dev.dominiklol.brokenportals.impl.compat.sable.network.crossdim

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets

class DimStraddleSync(
    val dim: ResourceKey<Level>, val idMost: Long, val idLeast: Long, val portal: Long, val kind: Int, val data: List<Double>,
) {
    companion object {
        @JvmField
        val ENDEC: StructEndec<DimStraddleSync> = StructEndecBuilder.of(
            CrossDimPackets.DIMENSION.fieldOf("dim", DimStraddleSync::dim),
            Endec.LONG.fieldOf("idMost", DimStraddleSync::idMost),
            Endec.LONG.fieldOf("idLeast", DimStraddleSync::idLeast),
            Endec.LONG.fieldOf("portal", DimStraddleSync::portal),
            Endec.VAR_INT.fieldOf("kind", DimStraddleSync::kind),
            Endec.DOUBLE.listOf().fieldOf("data", DimStraddleSync::data),
            ::DimStraddleSync
        )
    }
}