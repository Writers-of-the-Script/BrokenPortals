package dev.dominiklol.brokenportals.impl.item

import dev.dominiklol.brokenportals.impl.action.builder.ActionBuilderServer
import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.client.handling.ActionBuilderClient
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState

class ActionBuilderItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(hand)
        if (!player.isCreative || hand != InteractionHand.MAIN_HAND) return InteractionResultHolder.pass(stack)
        if (level.isClientSide && player.isShiftKeyDown) ActionBuilderClient.openModeMenu(stack)
        if (player is ServerPlayer) ActionBuilderServer.use(player, stack, null, null)
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
    }

    override fun useOn(context: UseOnContext): InteractionResult {
        val player = context.player ?: return InteractionResult.PASS
        if (!player.isCreative || context.hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS
        if (context.level.isClientSide && player.isShiftKeyDown &&
            context.level.getBlockEntity(context.clickedPos) !is PortalActionBlockEntity) {
            ActionBuilderClient.openModeMenu(context.itemInHand)
        }
        if (player is ServerPlayer) {
            ActionBuilderServer.use(player, context.itemInHand, context.clickedPos, context.clickedFace)
        }
        return InteractionResult.sidedSuccess(context.level.isClientSide)
    }

    override fun canAttackBlock(state: BlockState, level: Level, pos: BlockPos, player: Player): Boolean = false
}
