package dev.dominiklol.brokenportals.impl.editor

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class EditorShape(
    val mode: Int,
    val width: Double,
    val height: Double,
    val offsetRight: Double,
    val offsetUp: Double,
    val offsetFront: Double,
    val thickness: Double,
) {
    companion object {
        val ENDEC: StructEndec<EditorShape> = StructEndecBuilder.of(
            Endec.VAR_INT.fieldOf("mode", EditorShape::mode),
            Endec.DOUBLE.fieldOf("w", EditorShape::width),
            Endec.DOUBLE.fieldOf("h", EditorShape::height),
            Endec.DOUBLE.fieldOf("r", EditorShape::offsetRight),
            Endec.DOUBLE.fieldOf("u", EditorShape::offsetUp),
            Endec.DOUBLE.fieldOf("f", EditorShape::offsetFront),
            Endec.DOUBLE.fieldOf("t", EditorShape::thickness),
            ::EditorShape
        )
    }
}