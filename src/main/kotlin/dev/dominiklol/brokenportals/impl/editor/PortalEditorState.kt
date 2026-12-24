package dev.dominiklol.brokenportals.impl.editor

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import dev.dominiklol.brokenportals.impl.client.gui.StatusLine

data class PortalEditorState(
    val pos: Long,
    val dim: String,
    val config: PortalEditorConfig,
    val status: List<StatusLine>,
    val open: Boolean,
) {
    companion object {
        val ENDEC: StructEndec<PortalEditorState> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("pos", PortalEditorState::pos),
            Endec.STRING.fieldOf("dim", PortalEditorState::dim),
            PortalEditorConfig.ENDEC.fieldOf("config", PortalEditorState::config),
            StatusLine.ENDEC.listOf().fieldOf("status", PortalEditorState::status),
            Endec.BOOLEAN.fieldOf("open", PortalEditorState::open),
            ::PortalEditorState
        )
    }
}