package dev.dominiklol.brokenportals.impl.compat.sable.network.crossdim

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets

class DimSablePayload(val dim: ResourceKey<Level>, val kind: Int, val data: ByteArray) {
    companion object {
        @JvmField
        val ENDEC: StructEndec<DimSablePayload> = StructEndecBuilder.of(
            CrossDimPackets.DIMENSION.fieldOf("dim", DimSablePayload::dim),
            Endec.VAR_INT.fieldOf("kind", DimSablePayload::kind),
            Endec.BYTES.fieldOf("data", DimSablePayload::data),
            ::DimSablePayload
        )
    }
}