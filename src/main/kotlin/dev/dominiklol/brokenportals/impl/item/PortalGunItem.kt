package dev.dominiklol.brokenportals.impl.item

import net.minecraft.core.BlockPos
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState

class PortalGunItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> =
        InteractionResultHolder.pass(player.getItemInHand(hand))

    override fun useOn(context: UseOnContext): InteractionResult = InteractionResult.PASS

    override fun canAttackBlock(state: BlockState, level: Level, pos: BlockPos, player: Player): Boolean = false
}
