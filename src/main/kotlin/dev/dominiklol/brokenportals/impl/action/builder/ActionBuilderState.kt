package dev.dominiklol.brokenportals.impl.action.builder

import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

internal object ActionBuilderState {
    const val CLEAR_SELECTION = "CLEAR_SELECTION"
    private const val MODE = "actionBuilderMode"
    private const val DIMENSION = "actionDimension"
    private const val ACTION = "selectedAction"
    private const val CORNER = "triggerCorner"

    data class Selection(val dimension: String, val action: BlockPos, val corner: BlockPos?)

    fun mode(stack: ItemStack): ActionBuilderMode {
        val name = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getString(MODE)
        return ActionBuilderMode.entries.firstOrNull { it.name == name } ?: ActionBuilderMode.ADD_AREA
    }

    fun setMode(stack: ItemStack, mode: ActionBuilderMode) {
        if (mode(stack) == mode) return
        CustomData.update(DataComponents.CUSTOM_DATA, stack) {
            it.putString(MODE, mode.name)
            it.remove(CORNER)
        }
    }

    fun selection(stack: ItemStack): Selection? {
        val data = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: return null
        if (!data.contains(ACTION) || !data.contains(DIMENSION)) return null
        return Selection(data.getString(DIMENSION), BlockPos.of(data.getLong(ACTION)),
            if (data.contains(CORNER)) BlockPos.of(data.getLong(CORNER)) else null)
    }

    fun select(stack: ItemStack, pos: BlockPos, level: Level) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack) {
            it.putLong(ACTION, pos.asLong())
            it.putString(DIMENSION, level.dimension().location().toString())
            it.remove(CORNER)
        }
    }

    fun clearSelection(stack: ItemStack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack) {
            it.remove(DIMENSION)
            it.remove(ACTION)
            it.remove(CORNER)
        }
    }

    fun aimedArea(player: Player, action: PortalActionBlockEntity): Int? {
        val eye = player.eyePosition
        val reach = player.blockInteractionRange()
        val direction = player.lookAngle
        val end = eye.add(direction.scale(reach))
        val hit = player.level().clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
        val limit = if (hit.type == HitResult.Type.MISS) reach else eye.distanceTo(hit.location)
        val rayEnd = eye.add(direction.scale(limit + 1e-5))

        var nearest: Int? = null
        var distance = Double.POSITIVE_INFINITY
        var volume = Double.POSITIVE_INFINITY

        for ((index, area) in action.triggerAreas.withIndex()) {
            val box = action.triggerBounds(area)
            val point = if (box.contains(eye)) eye else box.clip(eye, rayEnd).orElse(null) ?: continue
            val hitDistance = eye.distanceToSqr(point)
            val boxVolume = box.xsize * box.ysize * box.zsize
            if (hitDistance < distance || (hitDistance == distance && boxVolume < volume)) {
                nearest = index
                distance = hitDistance
                volume = boxVolume
            }
        }

        return nearest
    }

    fun corner(stack: ItemStack, pos: BlockPos?) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack) {
            if (pos == null) it.remove(CORNER) else it.putLong(CORNER, pos.asLong())
        }
    }

    fun box(first: BlockPos, second: BlockPos): AABB = AABB(first).minmax(AABB(second))

    fun boxProblem(action: BlockPos, box: AABB): String? {
        val limit = PortalActionBlockEntity.MAX_SIZE
        if (box.xsize > limit || box.ysize > limit || box.zsize > limit) return "Trigger area is limited to ${limit.toInt()} blocks on each axis"
        val origin = Vec3.atCenterOf(action)
        val off = box.center.subtract(origin)
        val max = PortalActionBlockEntity.MAX_OFFSET
        if (kotlin.math.abs(off.x) > max || kotlin.math.abs(off.y) > max || kotlin.math.abs(off.z) > max) {
            return "The center of the trigger area must be within ${max.toInt()} blocks of the action on each axis"
        }
        return null
    }
}
