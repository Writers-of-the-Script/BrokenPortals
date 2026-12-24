package dev.dominiklol.brokenportals.impl.block

import dev.dominiklol.brokenportals.impl.client.handling.PortalActionClient
import dev.dominiklol.brokenportals.impl.registry.BPBlockEntities
import dev.dominiklol.brokenportals.impl.registry.BPItems
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.*
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityTicker
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DirectionProperty
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.EntityCollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape

class PortalActionBlock(properties: Properties) : Block(properties), EntityBlock {
    init {
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH))
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        builder.add(FACING)
    }

    companion object {
        @JvmField
        val FACING: DirectionProperty = BlockStateProperties.HORIZONTAL_FACING
    }

    override fun rotate(state: BlockState, rotation: Rotation): BlockState =
        state.setValue(FACING, rotation.rotate(state.getValue(FACING)))

    override fun mirror(state: BlockState, mirror: Mirror): BlockState =
        state.rotate(mirror.getRotation(state.getValue(FACING)))

    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity =
        BPBlockEntities.PORTAL_ACTION.create(pos, state)

    override fun <T : BlockEntity> getTicker(
        level: Level, state: BlockState, type: BlockEntityType<T>
    ): BlockEntityTicker<T>? {
        if (level.isClientSide) return null
        return BlockEntityTicker { lvl, _, _, be ->
            (be as? PortalActionBlockEntity)?.serverTick(lvl as ServerLevel)
        }
    }

    override fun useWithoutItem(
        state: BlockState, level: Level, pos: BlockPos, player: Player, hitResult: BlockHitResult
    ): InteractionResult {
        if (!player.isCreative || player.isShiftKeyDown || !player.mainHandItem.isEmpty) return InteractionResult.PASS
        if (level.isClientSide) PortalActionClient.onActionUsed(pos)
        return InteractionResult.sidedSuccess(level.isClientSide)
    }

    override fun getRenderShape(state: BlockState) = RenderShape.INVISIBLE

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
