package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.ryanhcode.sable.ActiveSableCompanion;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleEntities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ActiveSableCompanion.class, remap = false)
public abstract class ActiveSableCompanionStraddleMixin {
    @ModifyReturnValue(
        method = "getTrackingSubLevel(Lnet/minecraft/world/entity/Entity;)Ldev/ryanhcode/sable/sublevel/SubLevel;",
        at = @At("RETURN")
    )
    private SubLevel bp$imageTracking(SubLevel original, Entity entity) {
        return StraddleEntities.trackingOverride(entity, original);
    }

    @WrapMethod(method = "getEyePositionInterpolated")
    private Vec3 bp$riderEye(Entity entity, float partialTicks, Operation<Vec3> original) {
        return StraddleEntities.eyeInterpolated(entity, () -> original.call(entity, partialTicks));
    }
}
