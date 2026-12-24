package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleEntities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class LivingEntityDismountStraddleMixin {
    @Inject(method = "stopRiding", at = @At("RETURN"))
    private void bp$dismountThroughPortal(CallbackInfo ci) {
        StraddleEntities.afterDismount((Entity) (Object) this);
    }
}
