package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import net.minecraft.world.entity.Entity;
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleEntities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class EntityDismountStraddleMixin {
    @Inject(method = "stopRiding", at = @At("RETURN"))
    private void bp$dismountThroughPortal(CallbackInfo ci) {
        if (((Object) this instanceof Entity ent)) StraddleEntities.afterDismount(ent);
    }
}
