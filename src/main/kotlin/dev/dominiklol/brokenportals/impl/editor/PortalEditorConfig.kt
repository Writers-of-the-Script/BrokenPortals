package dev.dominiklol.brokenportals.impl.editor

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class PortalEditorConfig(
    val shape: EditorShape,
    val facing: EditorFacing,
    val link: EditorLink,
    val flags: EditorFlags,
    val name: String = "",
    val thicknessBox: EditorThicknessBox = EditorThicknessBox(),
) {
    companion object {
        val ENDEC: StructEndec<PortalEditorConfig> = StructEndecBuilder.of(
            EditorShape.ENDEC.fieldOf("shape", PortalEditorConfig::shape),
            EditorFacing.ENDEC.fieldOf("facing", PortalEditorConfig::facing),
            EditorLink.ENDEC.fieldOf("link", PortalEditorConfig::link),
            EditorFlags.ENDEC.fieldOf("flags", PortalEditorConfig::flags),
            Endec.STRING.fieldOf("name", PortalEditorConfig::name),
            EditorThicknessBox.ENDEC.fieldOf("thicknessBox", PortalEditorConfig::thicknessBox),
            ::PortalEditorConfig
        )
    }
}