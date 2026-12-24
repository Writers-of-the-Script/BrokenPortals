package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class ActionTiming(val seconds: Double, val easeType: Int, val easeMode: Int) {
    companion object {
        val ENDEC: StructEndec<ActionTiming> = StructEndecBuilder.of(
            Endec.DOUBLE.fieldOf("seconds", ActionTiming::seconds),
            Endec.VAR_INT.fieldOf("type", ActionTiming::easeType),
            Endec.VAR_INT.fieldOf("mode", ActionTiming::easeMode),
            ::ActionTiming
        )
    }
}