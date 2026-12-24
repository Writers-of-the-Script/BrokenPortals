package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.parsing.SmoothFloat;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SmoothFloat.class, remap = false)
public abstract class IrisSmoothFloatMixin {
    @Shadow private float accumulator;
    @Shadow private boolean hasInitialValue;

    @Inject(method = "updateAndGet", at = @At("HEAD"), cancellable = true)
    private void bp$holdInPortalFrame(float value, float halfLifeUp, float halfLifeDown, CallbackInfoReturnable<Float> cir) {
        if (hasInitialValue && IrisPortalFrames.shouldHoldSmoothing()) cir.setReturnValue(accumulator);
    }
}
