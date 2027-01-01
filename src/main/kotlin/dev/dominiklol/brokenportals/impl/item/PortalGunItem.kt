package dev.dominiklol.brokenportals.impl.item

import dev.dominiklol.brokenportals.impl.client.renderer.geo.item.PortalGunRenderer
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
import software.bernie.geckolib.animatable.GeoItem
import software.bernie.geckolib.animatable.SingletonGeoAnimatable
import software.bernie.geckolib.animatable.client.GeoRenderProvider
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache
import software.bernie.geckolib.animatable.instance.SingletonAnimatableInstanceCache
import software.bernie.geckolib.animation.AnimatableManager
import software.bernie.geckolib.animation.AnimationController
import software.bernie.geckolib.animation.PlayState
import software.bernie.geckolib.animation.RawAnimation
import java.util.function.Consumer

class PortalGunItem(properties: Properties) : Item(properties), GeoItem {
    init {
        SingletonGeoAnimatable.registerSyncedAnimatable(this)
    }

    private val cache: AnimatableInstanceCache = SingletonAnimatableInstanceCache(this)

    override fun getAnimatableInstanceCache(): AnimatableInstanceCache = cache

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> =
        InteractionResultHolder.pass(player.getItemInHand(hand))

    override fun useOn(context: UseOnContext): InteractionResult = InteractionResult.PASS

    override fun canAttackBlock(state: BlockState, level: Level, pos: BlockPos, player: Player): Boolean = false

    override fun registerControllers(reg: AnimatableManager.ControllerRegistrar) {
        val action = AnimationController(this, "action_controller", 0) { PlayState.STOP }
            .triggerableAnim("Equip", RawAnimation.begin().thenPlay("Equip"))
            .triggerableAnim("Shoot", RawAnimation.begin().thenPlay("Shoot"))
            .triggerableAnim("Reset", RawAnimation.begin().thenPlay("Reset"))
            .triggerableAnim("Unequip", RawAnimation.begin().thenPlay("Unequip"))

        reg.add(AnimationController(this, "main_controller", 0) { event ->
            if (!action.isPlayingTriggeredAnimation) {
                event.controller.setAnimation(
                    RawAnimation.begin().thenLoop("Idle")
                )

                PlayState.CONTINUE
            } else {
                PlayState.STOP
            }
        })

        reg.add(action)
    }

    override fun createGeoRenderer(consumer: Consumer<GeoRenderProvider>) {
        consumer.accept(object : GeoRenderProvider {
            private val renderer by lazy { PortalGunRenderer() }

            override fun getGeoItemRenderer() = renderer
        })
    }
}
