package dev.dominiklol.brokenportals.impl.mixin.compat.flywheel;

import dev.engine_room.flywheel.backend.engine.DrawManager;
import dev.dominiklol.brokenportals.impl.client.compat.flywheel.FlywheelStraddle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DrawManager.class, remap = false)
public abstract class FlywheelOriginStraddleMixin {
    @Inject(method = "onRenderOriginChanged", at = @At("HEAD"))
    private void bp$forgetCopies(CallbackInfo ci) {
        FlywheelStraddle.forgetAll();
    }
}
