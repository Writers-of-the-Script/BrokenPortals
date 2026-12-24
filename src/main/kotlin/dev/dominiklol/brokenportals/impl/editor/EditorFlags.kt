package dev.dominiklol.brokenportals.impl.editor

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class EditorFlags(
    val exitOnly: Boolean,
    val noRender: Boolean,
    val copyShapeToPartner: Boolean,
    val side: Int,
    val passThrough: Boolean,
    val roll: Float,
    val noSelfRender: Boolean,
    val interpolateGeometry: Boolean = false,
    val mirror: Boolean = false,
    val mobVision: Boolean = false,
) {
    companion object {
        val ENDEC: StructEndec<EditorFlags> = StructEndecBuilder.of(
            Endec.BOOLEAN.fieldOf("exitOnly", EditorFlags::exitOnly),
            Endec.BOOLEAN.fieldOf("noRender", EditorFlags::noRender),
            Endec.BOOLEAN.fieldOf("copyShape", EditorFlags::copyShapeToPartner),
            Endec.VAR_INT.fieldOf("side", EditorFlags::side),
            Endec.BOOLEAN.fieldOf("passThrough", EditorFlags::passThrough),
            Endec.FLOAT.fieldOf("roll", EditorFlags::roll),
            Endec.BOOLEAN.fieldOf("noSelfRender", EditorFlags::noSelfRender),
            Endec.BOOLEAN.fieldOf("interpolateGeometry", EditorFlags::interpolateGeometry),
            Endec.BOOLEAN.fieldOf("mirror", EditorFlags::mirror),
            Endec.BOOLEAN.fieldOf("mobVision", EditorFlags::mobVision),
            ::EditorFlags
        )
    }
}