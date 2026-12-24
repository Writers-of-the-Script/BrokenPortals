package dev.dominiklol.brokenportals.impl.routing

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation

data class PortalRouteUpdate(
    val master: GlobalPos,
    val entrance: GlobalPos,
    val clear: Boolean = false,
    val overridePrediction: Boolean = false,
) {
    companion object {
        internal val ADDRESS: StructEndec<GlobalPos> = StructEndecBuilder.of(
            Endec.STRING.fieldOf("dimension") { pos: GlobalPos -> pos.dimension().location().toString() },
            Endec.LONG.fieldOf("pos") { pos: GlobalPos -> pos.pos().asLong() }
        ) { dim, pos ->
            GlobalPos.of(
                ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(dim)),
                BlockPos.of(pos)
            )
        }

        val ENDEC: StructEndec<PortalRouteUpdate> = StructEndecBuilder.of(
            ADDRESS.fieldOf("master", PortalRouteUpdate::master),
            ADDRESS.fieldOf("entrance", PortalRouteUpdate::entrance),
            Endec.BOOLEAN.fieldOf("clear", PortalRouteUpdate::clear),
            Endec.BOOLEAN.fieldOf("overridePrediction", PortalRouteUpdate::overridePrediction),
            ::PortalRouteUpdate
        )
    }
}
