package dev.dominiklol.brokenportals.impl.editor

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class PortalEditorRequest(val pos: Long) {
    companion object {
        val ENDEC: StructEndec<PortalEditorRequest> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("pos", PortalEditorRequest::pos),
            ::PortalEditorRequest
        )
    }
}