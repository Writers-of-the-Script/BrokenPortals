package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class ActionConfig(
    val boxes: List<ActionBox>,
    val target: ActionTarget,
    val move: ActionMove,
    val timing: ActionTiming,
    val sound: ActionSound = ActionSound.NONE,
    val loop: ActionLoop = ActionLoop(),
    val name: String = "",
    val after: List<ActionAfter> = emptyList(),
) {
    companion object {
        val ENDEC: StructEndec<ActionConfig> = StructEndecBuilder.of(
            ActionBox.ENDEC.listOf().fieldOf("boxes", ActionConfig::boxes),
            ActionTarget.ENDEC.fieldOf("target", ActionConfig::target),
            ActionMove.ENDEC.fieldOf("move", ActionConfig::move),
            ActionTiming.ENDEC.fieldOf("timing", ActionConfig::timing),
            ActionSound.ENDEC.fieldOf("sound", ActionConfig::sound),
            ActionLoop.ENDEC.fieldOf("loop", ActionConfig::loop),
            Endec.STRING.fieldOf("name", ActionConfig::name),
            ActionAfter.ENDEC.listOf().fieldOf("after", ActionConfig::after),
            ::ActionConfig
        )
    }
}
