package dev.dominiklol.brokenportals.impl.mixin.compat.flywheel;

import dev.engine_room.flywheel.api.backend.RenderContext;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import dev.engine_room.flywheel.impl.visualization.VisualizationManagerImpl;
import dev.dominiklol.brokenportals.impl.client.compat.flywheel.FlywheelStraddle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = VisualizationManagerImpl.class, remap = false)
public abstract class FlywheelVisualizationStraddleMixin {
    @Inject(method = "beginFrame", at = @At("HEAD"))
    private void bp$straddleFrame(RenderContext context, CallbackInfo ci) {
        FlywheelStraddle.preFrame((VisualizationManager) this, context);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void bp$straddleTick(CallbackInfo ci) {
        FlywheelStraddle.tick();
    }
}
