package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import dev.dominiklol.brokenportals.impl.client.gui.StatusLine

data class ActionState(
    val pos: Long,
    val dim: String,
    val config: ActionConfig,
    val status: List<StatusLine>,
    val open: Boolean,
) {
    companion object {
        val ENDEC: StructEndec<ActionState> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("pos", ActionState::pos),
            Endec.STRING.fieldOf("dim", ActionState::dim),
            ActionConfig.ENDEC.fieldOf("config", ActionState::config),
            StatusLine.ENDEC.listOf().fieldOf("status", ActionState::status),
            Endec.BOOLEAN.fieldOf("open", ActionState::open),
            ::ActionState
        )
    }
}
