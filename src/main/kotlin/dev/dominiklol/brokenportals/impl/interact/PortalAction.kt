package dev.dominiklol.brokenportals.impl.interact

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import dev.dominiklol.brokenportals.impl.routing.PortalRouteUpdate

class PortalAction(val portal: BlockPos, val destination: GlobalPos, val data: ByteArray) {
    companion object {
        private val BLOCK_POS: Endec<BlockPos> = Endec.LONG.xmap({ BlockPos.of(it) }, { it.asLong() })

        @JvmField
        val ENDEC: StructEndec<PortalAction> = StructEndecBuilder.of(
            BLOCK_POS.fieldOf("portal", PortalAction::portal),
            PortalRouteUpdate.ADDRESS.fieldOf("destination", PortalAction::destination),
            Endec.BYTES.fieldOf("data", PortalAction::data),
            ::PortalAction
        )
    }
}