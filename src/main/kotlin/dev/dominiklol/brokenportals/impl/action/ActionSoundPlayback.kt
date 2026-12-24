package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class ActionSoundPlayback(val dim: String, val pos: Long, val sound: String, val volume: Float, val pitch: Float, val seed: Long) {
    companion object {
        val ENDEC: StructEndec<ActionSoundPlayback> = StructEndecBuilder.of(
            Endec.STRING.fieldOf("dim", ActionSoundPlayback::dim),
            Endec.LONG.fieldOf("pos", ActionSoundPlayback::pos),
            Endec.STRING.fieldOf("sound", ActionSoundPlayback::sound),
            Endec.FLOAT.fieldOf("volume", ActionSoundPlayback::volume),
            Endec.FLOAT.fieldOf("pitch", ActionSoundPlayback::pitch),
            Endec.LONG.fieldOf("seed", ActionSoundPlayback::seed),
            ::ActionSoundPlayback
        )
    }
}
