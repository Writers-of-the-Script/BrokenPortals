package dev.dominiklol.brokenportals.impl.item

import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.builder.PortalBuilderServer
import dev.dominiklol.brokenportals.impl.client.handling.PortalBuilderClient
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
import net.minecraft.core.BlockPos

class LinkerItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(hand)
        if (!player.isCreative || hand != InteractionHand.MAIN_HAND) return InteractionResultHolder.pass(stack)
        if (player.isShiftKeyDown) {
            if (level.isClientSide) PortalBuilderClient.open(stack)
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
        }
        if (player is ServerPlayer) PortalBuilderServer.useAir(player, stack)
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
    }

    override fun useOn(context: UseOnContext): InteractionResult {
        val player = context.player ?: return InteractionResult.PASS
        if (!player.isCreative || context.hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS
        if (player.isShiftKeyDown) {
            if (context.level.isClientSide) PortalBuilderClient.open(context.itemInHand)
        } else if (player is ServerPlayer) {
            PortalBuilderServer.use(player, context.itemInHand, context.clickedPos, context.clickedFace)
        }
        return InteractionResult.sidedSuccess(context.level.isClientSide)
    }

    override fun canAttackBlock(state: BlockState, level: Level, pos: BlockPos, player: Player): Boolean = false

    companion object {
        @Deprecated("Use PortalApi.link")
        fun link(a: PortalControllerBlockEntity, b: PortalControllerBlockEntity) {
            PortalApi.link(a, b)
        }
    }
}
