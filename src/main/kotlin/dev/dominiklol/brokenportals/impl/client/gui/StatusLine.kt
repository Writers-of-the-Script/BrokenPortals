package dev.dominiklol.brokenportals.impl.client.gui

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class StatusLine(val level: Int, val text: String) {
    companion object {
        const val OK = 0
        const val INFO = 1
        const val WARN = 2
        const val ERROR = 3

        fun ok(text: String) = StatusLine(OK, text)
        fun info(text: String) = StatusLine(INFO, text)
        fun warn(text: String) = StatusLine(WARN, text)
        fun error(text: String) = StatusLine(ERROR, text)

        val ENDEC: StructEndec<StatusLine> = StructEndecBuilder.of(
            Endec.VAR_INT.fieldOf("level", StatusLine::level),
            Endec.STRING.fieldOf("text", StatusLine::text),
            ::StatusLine
        )
    }
}