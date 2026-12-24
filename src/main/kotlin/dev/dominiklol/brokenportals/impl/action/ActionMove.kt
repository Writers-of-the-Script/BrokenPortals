package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class ActionMove(
    val doRoll: Boolean, val roll: Double,
    val doRight: Boolean, val right: Double,
    val doUp: Boolean, val up: Double,
    val doFront: Boolean, val front: Double,
    val relative: Boolean,
    val partner: Boolean,
    val continuous: Boolean,
    val single: Boolean
) {
    companion object {
        val ENDEC: StructEndec<ActionMove> = StructEndecBuilder.of(
            Endec.BOOLEAN.fieldOf("doRoll", ActionMove::doRoll),
            Endec.DOUBLE.fieldOf("roll", ActionMove::roll),
            Endec.BOOLEAN.fieldOf("doRight", ActionMove::doRight),
            Endec.DOUBLE.fieldOf("right", ActionMove::right),
            Endec.BOOLEAN.fieldOf("doUp", ActionMove::doUp),
            Endec.DOUBLE.fieldOf("up", ActionMove::up),
            Endec.BOOLEAN.fieldOf("doFront", ActionMove::doFront),
            Endec.DOUBLE.fieldOf("front", ActionMove::front),
            Endec.BOOLEAN.fieldOf("relative", ActionMove::relative),
            Endec.BOOLEAN.fieldOf("partner", ActionMove::partner),
            Endec.BOOLEAN.fieldOf("continuous", ActionMove::continuous),
            Endec.BOOLEAN.fieldOf("single", ActionMove::single),
            ::ActionMove
        )
    }
}