package dev.dominiklol.brokenportals.impl.editor

import dev.dominiklol.brokenportals.api.PortalThicknessBox
import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class EditorThicknessBox(
    val enabled: Boolean = false,
    val width: Double = 1.0,
    val height: Double = 1.0,
    val depth: Double = 1.0,
    val right: Double = 0.0,
    val up: Double = 0.0,
    val front: Double = 0.0,
) {
    fun box(): PortalThicknessBox? {
        if (!enabled) return null

        fun size(v: Double) = (v.takeIf { it.isFinite() } ?: 1.0)
            .coerceIn(PortalThicknessBox.MIN_SIZE, PortalThicknessBox.MAX_SIZE)

        fun offset(v: Double) = (v.takeIf { it.isFinite() } ?: 0.0)
            .coerceIn(-PortalThicknessBox.MAX_OFFSET, PortalThicknessBox.MAX_OFFSET)

        return PortalThicknessBox(size(width), size(height), size(depth), offset(right), offset(up), offset(front))
    }

    companion object {
        val ENDEC: StructEndec<EditorThicknessBox> = StructEndecBuilder.of(
            Endec.BOOLEAN.fieldOf("enabled", EditorThicknessBox::enabled),
            Endec.DOUBLE.fieldOf("w", EditorThicknessBox::width),
            Endec.DOUBLE.fieldOf("h", EditorThicknessBox::height),
            Endec.DOUBLE.fieldOf("d", EditorThicknessBox::depth),
            Endec.DOUBLE.fieldOf("r", EditorThicknessBox::right),
            Endec.DOUBLE.fieldOf("u", EditorThicknessBox::up),
            Endec.DOUBLE.fieldOf("f", EditorThicknessBox::front),
            ::EditorThicknessBox
        )
    }
}
