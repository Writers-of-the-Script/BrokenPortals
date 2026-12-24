package dev.dominiklol.brokenportals.impl.builder

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class PortalBuilderModeRequest(val mode: Int) {
    companion object {
        const val CLEAR_SELECTION = -1

        val ENDEC: StructEndec<PortalBuilderModeRequest> = StructEndecBuilder.of(
            Endec.VAR_INT.fieldOf("mode", PortalBuilderModeRequest::mode),
            ::PortalBuilderModeRequest
        )
    }
}
