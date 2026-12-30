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
    val orientedCollision: Boolean = false,
    val pitch: Float = 0f,
    val yaw: Float = 0f,
    val rotateAperture: Boolean = false,
    val deepView: Boolean = false,
    val noFog: Boolean = false,
) {
    private data class Obb(val collision: Boolean, val pitch: Float, val yaw: Float, val aperture: Boolean) {
        companion object {
            val ENDEC: StructEndec<Obb> = StructEndecBuilder.of(
                Endec.BOOLEAN.fieldOf("collision", Obb::collision),
                Endec.FLOAT.fieldOf("pitch", Obb::pitch),
                Endec.FLOAT.fieldOf("yaw", Obb::yaw),
                Endec.BOOLEAN.fieldOf("aperture", Obb::aperture),
                ::Obb
            )
        }
    }

    private val obb get() = Obb(orientedCollision, pitch, yaw, rotateAperture)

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
            Obb.ENDEC.fieldOf("obb", EditorFlags::obb),
            Endec.BOOLEAN.fieldOf("deepView", EditorFlags::deepView),
            Endec.BOOLEAN.fieldOf("noFog", EditorFlags::noFog)
        ) { exitOnly, noRender, copyShape, side, passThrough, roll, noSelfRender, interpolateGeometry, mirror, mobVision, obb, deepView, noFog ->
            EditorFlags(exitOnly, noRender, copyShape, side, passThrough, roll, noSelfRender, interpolateGeometry,
                mirror, mobVision, obb.collision, obb.pitch, obb.yaw, obb.aperture, deepView, noFog)
        }
    }
}