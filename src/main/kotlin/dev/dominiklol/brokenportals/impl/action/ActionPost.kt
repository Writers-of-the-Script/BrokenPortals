package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec

enum class ActionPost(val label: String, val requiresPair: Boolean = false) {
    NONE("None"),
    DISABLE_PAIR("Disable portal pair", requiresPair = true),
    ENABLE_PAIR("Enable portal pair", requiresPair = true),
    EXIT_ONLY_TARGET("Make target exit-only"),
    ALLOW_TARGET_ENTRY("Allow entry at target"),
    HIDE_TARGET("Hide target view"),
    SHOW_TARGET("Show target view"),
    ACTIVATE_ACTION("Activate action"),
    EMIT_EVENT("Emit event"),
    SET_ENTRANCE("Set N:1 entrance"),
    CLEAR_ENTRANCE("Clear N:1 route"),
    WAIT("Wait"),
    CROSSING("Wait for crossing"),
    RESTORE("Restore motion"),
    RANDOM("Random action"),
    CYCLE("Cycle actions"),
    REARM("Rearm single trigger");

    val launches get() = this == ACTIVATE_ACTION || this == RANDOM || this == CYCLE
    val allowsSelf get() = this == REARM || this == RESTORE
    val actionBlock get() = launches || allowsSelf
    val multiple get() = this == RANDOM || this == CYCLE || this == SET_ENTRANCE
    val route get() = this == SET_ENTRANCE || this == CLEAR_ENTRANCE
    val targeted get() = this != EMIT_EVENT && this != WAIT && this != NONE
    val timed get() = this == WAIT || this == CROSSING || this == RESTORE

    companion object {
        val ENDEC: Endec<ActionPost> = Endec.STRING.xmap(::fromId, ActionPost::name)

        fun fromId(id: String): ActionPost = entries.firstOrNull { it.name == id } ?: NONE
    }
}
