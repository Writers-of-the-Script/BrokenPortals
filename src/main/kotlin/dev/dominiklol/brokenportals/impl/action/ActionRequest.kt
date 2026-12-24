package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class ActionRequest(val pos: Long) {
    companion object {
        val ENDEC: StructEndec<ActionRequest> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("pos", ActionRequest::pos),
            ::ActionRequest
        )
    }
}