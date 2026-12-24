package dev.dominiklol.brokenportals.impl.crossdim

import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets

data class DimSwitched(val dim: ResourceKey<Level>) {
    companion object {
        @JvmField
        val ENDEC: StructEndec<DimSwitched> = StructEndecBuilder.of(
            CrossDimPackets.DIMENSION.fieldOf("dim", DimSwitched::dim),
            ::DimSwitched
        )
    }
}