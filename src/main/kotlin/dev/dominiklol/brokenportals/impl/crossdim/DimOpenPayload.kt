package dev.dominiklol.brokenportals.impl.crossdim

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import net.minecraft.world.level.dimension.DimensionType
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets

data class DimOpenPayload(
    val dim: ResourceKey<Level>,
    val type: ResourceKey<DimensionType>,
    val hashedSeed: Long,
    val flat: Boolean,
    val debug: Boolean,
    val centerX: Int,
    val centerZ: Int
) {
    companion object {
        @JvmField
        val ENDEC: StructEndec<DimOpenPayload> = StructEndecBuilder.of(
            CrossDimPackets.DIMENSION.fieldOf("dim", DimOpenPayload::dim),
            CrossDimPackets.DIMENSION_TYPE.fieldOf("type", DimOpenPayload::type),
            Endec.LONG.fieldOf("hashed_seed", DimOpenPayload::hashedSeed),
            Endec.BOOLEAN.fieldOf("flat", DimOpenPayload::flat),
            Endec.BOOLEAN.fieldOf("debug", DimOpenPayload::debug),
            Endec.VAR_INT.fieldOf("center_x", DimOpenPayload::centerX),
            Endec.VAR_INT.fieldOf("center_z", DimOpenPayload::centerZ),
            ::DimOpenPayload
        )
    }
}