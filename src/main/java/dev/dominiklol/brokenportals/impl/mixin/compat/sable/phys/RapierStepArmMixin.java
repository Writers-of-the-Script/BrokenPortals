/*
 * Portions derived from IPSable (ipl.sable.mixin.IplRapierStepArmMixin),
 * Copyright the IPSable authors, licensed under the Apache License 2.0. Modified for The Broken Script.
 */
package dev.dominiklol.brokenportals.impl.mixin.compat.sable.phys;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dominiklol.brokenportals.impl.compat.sable.physics.PortalFusedStep;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline", remap = false)
public abstract class RapierStepArmMixin {
    @WrapOperation(
        method = "physicsTick",
        at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/physics/impl/rapier/Rapier3D;step(JD)V"),
        remap = false
    )
    private void bp$armWorldStep(long sceneHandle, double timeStep, Operation<Void> original) {
        if (PortalFusedStep.mayStepWorld()) original.call(sceneHandle, timeStep);
    }
}
