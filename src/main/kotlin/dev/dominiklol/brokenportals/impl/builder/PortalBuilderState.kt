package dev.dominiklol.brokenportals.impl.builder

import dev.dominiklol.brokenportals.api.PortalOrientation
import dev.dominiklol.brokenportals.api.PortalShape
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData
import kotlin.math.abs

internal object PortalBuilderState {
    private const val MODE = "builderMode"
    private const val SELECTED = "builderSelected"
    private const val PAIR = "builderPair"

    @JvmRecord
    data class Selection(
        val pos: BlockPos,
        val dim: String,
        val orientation: PortalOrientation,
        val size: OpeningSize? = null,
    )

    data class OpeningSize(val width: Double, val height: Double) {
        fun matches(shape: PortalShape): Boolean =
            !shape.infinite && abs(width - shape.width) < 1e-6 && abs(height - shape.height) < 1e-6

        fun label(): String = "${format(width)} × ${format(height)}"

        private fun format(value: Double): String =
            if (value == value.toInt().toDouble()) value.toInt().toString() else value.toString()
    }

    fun mode(stack: ItemStack): PortalBuilderMode = PortalBuilderMode.fromId(
        stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.takeIf { it.contains(MODE) }?.getInt(MODE) ?: PortalBuilderMode.CREATE.id
    ) ?: PortalBuilderMode.CREATE

    fun setMode(stack: ItemStack, mode: PortalBuilderMode) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack) {
            it.putInt(MODE, mode.id)
            it.remove(SELECTED)
            it.remove(PAIR)
        }
    }

    fun clearSelection(stack: ItemStack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack) {
            it.remove(SELECTED)
            it.remove(PAIR)
        }
    }

    fun selected(stack: ItemStack): Selection? = read(stack, SELECTED)
    fun pair(stack: ItemStack): Selection? = read(stack, PAIR)
    fun select(stack: ItemStack, value: Selection?) = write(stack, SELECTED, value)
    fun pair(stack: ItemStack, value: Selection?) = write(stack, PAIR, value)

    private fun read(stack: ItemStack, key: String): Selection? {
        val data = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: return null

        if (!data.contains(key)) return null

        val tag = data.getCompound(key)

        val orientation = PortalOrientation(
            Direction.from3DDataValue(tag.getInt("front")),
            Direction.from3DDataValue(tag.getInt("top")), false,
        )

        if (!orientation.isValid) return null
        val width = tag.getDouble("width")
        val height = tag.getDouble("height")
        val size = if (width > 0 && height > 0 && width.isFinite() && height.isFinite()) OpeningSize(width, height) else null
        return Selection(BlockPos.of(tag.getLong("pos")), tag.getString("dim"), orientation, size)
    }

    private fun write(stack: ItemStack, key: String, value: Selection?) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack) { data ->
            if (value == null) data.remove(key)
            else data.put(key, CompoundTag().apply {
                putLong("pos", value.pos.asLong())
                putString("dim", value.dim)
                putInt("front", value.orientation.front.get3DDataValue())
                putInt("top", value.orientation.top.get3DDataValue())
                value.size?.let {
                    putDouble("width", it.width)
                    putDouble("height", it.height)
                }
            })
        }
    }
}
