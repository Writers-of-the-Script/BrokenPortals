package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.nbt.CompoundTag

data class ActionLoop(
    val enabled: Boolean = false,
    val seconds: Double = 2.0,
    val roll: Double = 0.0,
    val right: Double = 0.0,
    val up: Double = 0.0,
    val front: Double = 0.0,
    val width: Double = 0.0,
    val height: Double = 0.0,
) {
    fun save() = CompoundTag().apply {
        putBoolean("enabled", enabled)
        putDouble("seconds", seconds)
        putDouble("roll", roll)
        putDouble("right", right)
        putDouble("up", up)
        putDouble("front", front)
        putDouble("width", width)
        putDouble("height", height)
    }

    companion object {
        const val MIN_SECONDS = 0.1

        val ENDEC: StructEndec<ActionLoop> = StructEndecBuilder.of(
            Endec.BOOLEAN.fieldOf("enabled", ActionLoop::enabled),
            Endec.DOUBLE.fieldOf("seconds", ActionLoop::seconds),
            Endec.DOUBLE.fieldOf("roll", ActionLoop::roll),
            Endec.DOUBLE.fieldOf("right", ActionLoop::right),
            Endec.DOUBLE.fieldOf("up", ActionLoop::up),
            Endec.DOUBLE.fieldOf("front", ActionLoop::front),
            Endec.DOUBLE.fieldOf("width", ActionLoop::width),
            Endec.DOUBLE.fieldOf("height", ActionLoop::height),
            ::ActionLoop
        )

        fun load(tag: CompoundTag) = ActionLoop(
            tag.getBoolean("enabled"),
            tag.getDouble("seconds").takeIf { it.isFinite() && it >= MIN_SECONDS } ?: 2.0,
            tag.getDouble("roll"), tag.getDouble("right"), tag.getDouble("up"), tag.getDouble("front"),
            tag.getDouble("width"), tag.getDouble("height"),
        )
    }
}
