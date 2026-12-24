package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.pathways.CenterDepthSampler;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CenterDepthSampler.class, remap = false)
public abstract class IrisCenterDepthMixin {
    @Inject(method = "sampleCenterDepth", at = @At("HEAD"), cancellable = true)
    private void bp$skipInPortalFrame(CallbackInfo ci) {
        if (IrisPortalFrames.isInFrame()) ci.cancel();
    }
}
