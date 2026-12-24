package dev.dominiklol.brokenportals.impl.mixin.compat.sable.phys;

import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import dev.dominiklol.brokenportals.impl.compat.sable.physics.PortalFusedStep;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SubLevelPhysicsSystem.class, remap = false)
public abstract class SubLevelPhysicsSystemCallbackLevelMixin {
    @Inject(method = "getCurrentlySteppingSystem", at = @At("HEAD"), cancellable = true)
    private static void bp$contactLevel(CallbackInfoReturnable<SubLevelPhysicsSystem> cir) {
        SubLevelPhysicsSystem system = PortalFusedStep.systemForCallback();
        if (system != null) cir.setReturnValue(system);
    }
}
