package dev.dominiklol.brokenportals.impl.block

import dev.dominiklol.brokenportals.impl.compat.simulated.PortalSubLevelGuard
import dev.dominiklol.brokenportals.impl.registry.BPItems
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.EntityCollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import net.thebrokenscript.brokencore.api.dsl.c

@Deprecated("Use fixed-size portal shapes and the Portal Builder")
class PortalExtenderBlock(properties: Properties) : Block(properties) {
    override fun appendHoverText(
        stack: ItemStack,
        context: Item.TooltipContext,
        tooltipComponents: MutableList<Component>,
        tooltipFlag: TooltipFlag
    ) {
        tooltipComponents += "Legacy System for portals, do not use".c
    }

    override fun getRenderShape(state: BlockState) = RenderShape.INVISIBLE

    override fun getStateForPlacement(context: BlockPlaceContext): BlockState? =
        PortalSubLevelGuard.placementState(context, super.getStateForPlacement(context))

    override fun onPlace(state: BlockState, level: Level, pos: BlockPos, oldState: BlockState, movedByPiston: Boolean) {
        super.onPlace(state, level, pos, oldState, movedByPiston)
        if (level is ServerLevel && !oldState.`is`(this)) PortalControllerBlockEntity.markBoxesDirty(level, pos)
    }

    override fun onRemove(state: BlockState, level: Level, pos: BlockPos, newState: BlockState, movedByPiston: Boolean) {
        if (level is ServerLevel && !newState.`is`(this)) PortalControllerBlockEntity.markBoxesDirty(level, pos)
        super.onRemove(state, level, pos, newState, movedByPiston)
    }

    override fun tick(state: BlockState, level: ServerLevel, pos: BlockPos, random: RandomSource) {
        super.tick(state, level, pos, random)
        PortalSubLevelGuard.checkPlaced(level, pos)
    }

    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape =
        portalEditorShape(context)

    override fun getCollisionShape(
        state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext
    ): VoxelShape = Shapes.empty()

    private fun portalEditorShape(context: CollisionContext): VoxelShape {
        if (context is EntityCollisionContext) {
            val ent = context.entity

            if (ent is Player) {
                if (ent.mainHandItem.`is`(BPItems.LINKER) || ent.offhandItem.`is`(BPItems.LINKER) || ent.isCreative) {
                    return Shapes.block()
                }
            }
        }

        return if (context.isHoldingItem(BPItems.LINKER.get())) Shapes.block() else Shapes.empty()
    }
}