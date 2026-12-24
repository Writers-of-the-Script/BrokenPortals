package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class ActionTarget(val set: Boolean, val pos: Long, val dim: String) {
    companion object {
        val ENDEC: StructEndec<ActionTarget> = StructEndecBuilder.of(
            Endec.BOOLEAN.fieldOf("set", ActionTarget::set),
            Endec.LONG.fieldOf("pos", ActionTarget::pos),
            Endec.STRING.fieldOf("dim", ActionTarget::dim),
            ::ActionTarget
        )
    }
}