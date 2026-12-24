package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class ActionApply(val pos: Long, val config: ActionConfig, val test: Boolean) {
    companion object {
        val ENDEC: StructEndec<ActionApply> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("pos", ActionApply::pos),
            ActionConfig.ENDEC.fieldOf("config", ActionApply::config),
            Endec.BOOLEAN.fieldOf("test", ActionApply::test),
            ::ActionApply
        )
    }
}