package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class ActionSound(val set: Boolean, val id: String, val volume: Double, val pitch: Double) {
    companion object {
        val NONE = ActionSound(false, "", 1.0, 1.0)

        val ENDEC: StructEndec<ActionSound> = StructEndecBuilder.of(
            Endec.BOOLEAN.fieldOf("set", ActionSound::set),
            Endec.STRING.fieldOf("id", ActionSound::id),
            Endec.DOUBLE.fieldOf("volume", ActionSound::volume),
            Endec.DOUBLE.fieldOf("pitch", ActionSound::pitch),
            ::ActionSound
        )
    }
}