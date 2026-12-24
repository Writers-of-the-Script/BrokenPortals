package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.nbt.CompoundTag

data class ActionBox(
    val sizeX: Double, val sizeY: Double, val sizeZ: Double,
    val offsetX: Double, val offsetY: Double, val offsetZ: Double,
) {
    fun save() = CompoundTag().also(::saveTo)

    fun saveTo(tag: CompoundTag) = with(tag) {
        putDouble("sx", sizeX); putDouble("sy", sizeY); putDouble("sz", sizeZ)
        putDouble("ox", offsetX); putDouble("oy", offsetY); putDouble("oz", offsetZ)
    }

    companion object {
        val DEFAULT = ActionBox(3.0, 3.0, 3.0, 0.0, 0.0, 0.0)

        fun load(tag: CompoundTag) = ActionBox(
            tag.getDouble("sx").takeIf { tag.contains("sx") } ?: DEFAULT.sizeX,
            tag.getDouble("sy").takeIf { tag.contains("sy") } ?: DEFAULT.sizeY,
            tag.getDouble("sz").takeIf { tag.contains("sz") } ?: DEFAULT.sizeZ,
            tag.getDouble("ox"), tag.getDouble("oy"), tag.getDouble("oz"),
        )

        val ENDEC: StructEndec<ActionBox> = StructEndecBuilder.of(
            Endec.DOUBLE.fieldOf("sx", ActionBox::sizeX),
            Endec.DOUBLE.fieldOf("sy", ActionBox::sizeY),
            Endec.DOUBLE.fieldOf("sz", ActionBox::sizeZ),
            Endec.DOUBLE.fieldOf("ox", ActionBox::offsetX),
            Endec.DOUBLE.fieldOf("oy", ActionBox::offsetY),
            Endec.DOUBLE.fieldOf("oz", ActionBox::offsetZ),
            ::ActionBox
        )
    }
}
