package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class EntityPortalPassMixin {
    @WrapMethod(method = "collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;")
    private Vec3 bp$collideAcrossPortal(Vec3 motion, Operation<Vec3> original) {
        if ((Object) this instanceof Player player) {
            return PortalCollision.collide(player, motion, original::call);
        }
        return original.call(motion);
    }

    @Inject(method = "isInWall", at = @At("HEAD"), cancellable = true)
    private void bp$noSuffocationInPortal(CallbackInfoReturnable<Boolean> cir) {
        if (PortalCollision.inOpening((Entity) (Object) this)) cir.setReturnValue(false);
    }
}
