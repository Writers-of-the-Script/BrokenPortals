package dev.dominiklol.brokenportals.impl.editor

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder


data class EditorFacing(
    val front: Int,
    val top: Int,
    val mirrored: Boolean,
    val planeOffset: Double,
    val shiftRight: Double = 0.0,
    val shiftUp: Double = 0.0,
    val shiftFront: Double = 0.0,
) {
    companion object {
        val ENDEC: StructEndec<EditorFacing> = StructEndecBuilder.of(
            Endec.VAR_INT.fieldOf("front", EditorFacing::front),
            Endec.VAR_INT.fieldOf("top", EditorFacing::top),
            Endec.BOOLEAN.fieldOf("mirrored", EditorFacing::mirrored),
            Endec.DOUBLE.fieldOf("planeOffset", EditorFacing::planeOffset),
            Endec.DOUBLE.fieldOf("shiftRight", EditorFacing::shiftRight),
            Endec.DOUBLE.fieldOf("shiftUp", EditorFacing::shiftUp),
            Endec.DOUBLE.fieldOf("shiftFront", EditorFacing::shiftFront),
            ::EditorFacing
        )
    }
}