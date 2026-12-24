package dev.dominiklol.brokenportals.impl.mixin.compat.lithium;

import net.caffeinemc.mods.lithium.common.entity.LithiumEntityCollisions;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(value = LithiumEntityCollisions.class, remap = false)
public abstract class LithiumSupportingBlockPortalMixin {
    @Inject(method = "getSupportingCollisionForEntity", at = @At("HEAD"), cancellable = true)
    private static void bp$skipNearPortal(Level world, Entity entity, AABB entityBoundingBox, CallbackInfoReturnable<VoxelShape> cir) {
        if (entity != null && PortalCollision.inOpening(entity)) cir.setReturnValue(null);
    }
}
