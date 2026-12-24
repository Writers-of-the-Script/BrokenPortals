package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleReach;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Player.class, priority = 1200)
public abstract class PlayerStraddleReachMixin {
    @Inject(method = "canInteractWithBlock", at = @At("HEAD"), cancellable = true)
    private void bp$straddleBlockReach(BlockPos pos, double slop, CallbackInfoReturnable<Boolean> cir) {
        if (StraddleReach.canInteractWithBlock((Player) (Object) this, pos, slop)) cir.setReturnValue(true);
    }

    @Inject(method = "canInteractWithEntity(Lnet/minecraft/world/phys/AABB;D)Z", at = @At("HEAD"), cancellable = true)
    private void bp$straddleEntityReach(AABB box, double slop, CallbackInfoReturnable<Boolean> cir) {
        if (StraddleReach.canInteractWithEntity((Player) (Object) this, box, slop)) cir.setReturnValue(true);
    }
}
