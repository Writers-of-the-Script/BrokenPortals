package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import dev.ryanhcode.sable.mixinhelpers.entity.entity_riding_sub_level_vehicle.EntityRidingSubLevelVehicleHelper;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleEntities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EntityRidingSubLevelVehicleHelper.class, remap = false)
public abstract class SableRiderStraddleMixin {
    @Inject(
        method = "kickRidingEntity(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Ldev/ryanhcode/sable/sublevel/SubLevel;)Lnet/minecraft/world/phys/Vec3;",
        at = @At("HEAD"), cancellable = true
    )
    private static void bp$throughPortal(Entity entity, Vec3 position, SubLevel subLevel, CallbackInfoReturnable<Vec3> cir) {
        Vec3 placed = StraddleEntities.kickRider(entity, position, subLevel);
        if (placed != null) cir.setReturnValue(placed);
    }
}
