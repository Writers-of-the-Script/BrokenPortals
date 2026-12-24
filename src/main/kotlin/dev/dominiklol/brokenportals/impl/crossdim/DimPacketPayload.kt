package dev.dominiklol.brokenportals.impl.crossdim

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets

class DimPacketPayload(val dim: ResourceKey<Level>, val data: ByteArray) {
    companion object {
        @JvmField
        val ENDEC: StructEndec<DimPacketPayload> = StructEndecBuilder.of(
            CrossDimPackets.DIMENSION.fieldOf("dim", DimPacketPayload::dim),
            Endec.BYTES.fieldOf("data", DimPacketPayload::data),
            ::DimPacketPayload
        )
    }
}