/*
 * Portions derived from IPSable (ipl.sable.mixin.IplFusedStepMixin),
 * Copyright the IPSable authors, licensed under the Apache License 2.0. Modified for The Broken Script's portals.
 */
package dev.dominiklol.brokenportals.impl.mixin.compat.sable.phys;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import dev.dominiklol.brokenportals.impl.compat.sable.physics.PortalFusedStep;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SubLevelPhysicsSystem.class, remap = false)
public abstract class SubLevelPhysicsSystemFusedStepMixin {
    @Inject(method = "tick", at = @At("HEAD"), remap = false)
    private void bp$noteTick(SubLevelContainer sidelessContainer, CallbackInfo ci) {
        PortalFusedStep.onSystemTick((SubLevelPhysicsSystem) (Object) this);
    }

    @Inject(method = "tickPipelinePhysics", at = @At("HEAD"), cancellable = true, remap = false)
    private void bp$fuseStep(ServerSubLevelContainer container, CallbackInfo ci) {
        if (PortalFusedStep.onTickPipelinePhysics((SubLevelPhysicsSystem) (Object) this)) ci.cancel();
    }

    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/sublevel/ServerSubLevel;updateLastPose()V"),
        remap = false
    )
    private void bp$skipLastPoseAfterFusedStep(ServerSubLevel subLevel, Operation<Void> original) {
        if (!PortalFusedStep.lastPoseAlreadyRecorded((SubLevelPhysicsSystem) (Object) this)) original.call(subLevel);
    }
}
