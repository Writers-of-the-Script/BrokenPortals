package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.uniforms.transforms.SmoothedFloat;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SmoothedFloat.class, remap = false)
public abstract class IrisSmoothedFloatMixin {
    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private void bp$freezeInPortalFrame(CallbackInfo ci) {
        if (IrisPortalFrames.shouldFreezeSharedState()) ci.cancel();
    }
}
