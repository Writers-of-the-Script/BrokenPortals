package dev.dominiklol.brokenportals.impl.editor

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class PortalEditorApply(val pos: Long, val config: PortalEditorConfig) {
    companion object {
        val ENDEC: StructEndec<PortalEditorApply> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("pos", PortalEditorApply::pos),
            PortalEditorConfig.ENDEC.fieldOf("config", PortalEditorApply::config),
            ::PortalEditorApply
        )
    }
}