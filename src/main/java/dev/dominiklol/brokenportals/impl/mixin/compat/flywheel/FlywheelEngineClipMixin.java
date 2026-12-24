package dev.dominiklol.brokenportals.impl.mixin.compat.flywheel;

import dev.engine_room.flywheel.backend.engine.EngineImpl;
import dev.dominiklol.brokenportals.impl.client.compat.flywheel.FlywheelStraddle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EngineImpl.class, remap = false)
public abstract class FlywheelEngineClipMixin {
    @Inject(
        method = "render",
        at = @At(value = "INVOKE", target = "Ldev/engine_room/flywheel/backend/engine/DrawManager;render(Ldev/engine_room/flywheel/backend/engine/LightStorage;Ldev/engine_room/flywheel/backend/engine/embed/EnvironmentStorage;)V")
    )
    private void bp$clipOnRender(CallbackInfo ci) {
        FlywheelStraddle.beforeDraw();
    }

    @Inject(
        method = "renderCrumbling",
        at = @At(value = "INVOKE", target = "Ldev/engine_room/flywheel/backend/engine/DrawManager;renderCrumbling(Ljava/util/List;)V")
    )
    private void bp$clipOnCrumbling(CallbackInfo ci) {
        FlywheelStraddle.beforeDraw();
    }

    @Inject(method = {"render", "renderCrumbling"}, at = @At("RETURN"))
    private void bp$clipOff(CallbackInfo ci) {
        FlywheelStraddle.afterDraw();
    }
}
